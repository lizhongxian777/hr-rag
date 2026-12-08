package com.hrrag.rag;

import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.config.AppProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * RAG 问答引擎（检索增强生成）。
 *
 * <p><b>核心流程：</b>
 * <pre>
 * 问题 → 混合检索(BM25 + 向量 → RRF → CrossEncoder 重排) → 组装带编号的上下文
 *      → Qwen 生成(强约束 prompt) → 返回答案 + 溯源片段
 * </pre>
 * </p>
 *
 * <p><b>防幻觉设计（本系统核心创新点，可作为论文重点）：</b>
 * <ol>
 *   <li>检索不到相关内容时<b>不调用大模型</b>，直接返回固定话术，从源头杜绝编造；</li>
 *   <li>System Prompt 强制"仅依据资料回答 + 必须标注 [n] + 资料不足要明说"；</li>
 *   <li>上下文以编号块注入，答案中的 [n] 与前端溯源面板一一对应，用户可回查国标原文；</li>
 *   <li>温度设为 0.2，降低生成的随机性；</li>
 *   <li>每条问答的引用片段快照落库（chat_message_source），事后可审计。</li>
 * </ol>
 * </p>
 */
@Slf4j
@Service
public class RagQaService {

    /** 未检索到依据时的固定回复（不调用大模型） */
    public static final String NO_CONTEXT_ANSWER =
            "知识库中暂未检索到与您问题直接相关的规范条文。建议您：\n"
                    + "1. 换一种说法描述问题，例如补充施工部位（卫生间/厨房/墙面）与工艺名称（防水/闭水试验/开槽）；\n"
                    + "2. 联系施工方或当地住建部门确认当地执行的具体标准。\n"
                    + "为避免误导，本条回复未调用大模型生成。";

    private final HybridRetriever hybridRetriever;
    private final AppProperties properties;
    private final ChatClient chatClient;
    private final String systemPrompt;
    private final String modelName;
    private final SemanticCache semanticCache;

    /** 生成结果 */

    /** cached=true 表示这条回答来自语义缓存，未走检索与生成 */
    public record Answer(String text, String model, long latencyMs, List<RetrievalHit> sources,
                         int promptTokens, int completionTokens, boolean cached) {
        public Answer(String text, String model, long latencyMs, List<RetrievalHit> sources,
                      int promptTokens, int completionTokens) {
            this(text, model, latencyMs, sources, promptTokens, completionTokens, false);
        }
    }

    public RagQaService(HybridRetriever hybridRetriever,
                        AppProperties properties,
                        SemanticCache semanticCache,
                        ChatModel chatModel,
                        @Value("classpath:prompts/qa-system.st") Resource systemPromptResource,
                        @Value("${spring.ai.openai.chat.options.model:qwen-plus}") String modelName) throws IOException {
        this.hybridRetriever = hybridRetriever;
        this.properties = properties;
        this.semanticCache = semanticCache;
        this.chatClient = ChatClient.builder(chatModel).build();
        this.systemPrompt = systemPromptResource.getContentAsString(StandardCharsets.UTF_8);
        this.modelName = modelName;
    }

    /**
     * 回答用户问题。
     *
     * @param question 用户问题（已去空格）
     * @return 答案、耗时、命中片段、token 用量
     */
    public Answer answer(String question) {
        return answer(question, null, List.of());
    }

    /**
     * 回答用户问题（带房屋档案上下文）。
     *
     * <p>房屋信息以"用户档案"段落注入提示词，让国标条文落到"你家 89㎡ 三室两厅"的
     * 具体场景里；档案不影响检索，只影响生成。联网热点模式不走本方法（不检索知识库）。</p>
     *
     * @param houseProfile 已格式化好的房屋档案文本，null 表示不启用
     */
    public Answer answer(String question, String houseProfile) {
        return answer(question, houseProfile, List.of());
    }

    /**
     * 带多轮上下文的重载（V2.7 / 需求 C-01）。
     *
     * <p>历史只用于理解指代与延续话题，<b>不作为规范依据</b>；带历史的请求一律跳过语义缓存，
     * 否则同一个「那地下室呢」可能命中别人的通用答案，造成上下文串味。</p>
     *
     * @param history 由 ChatService 组装好的最近若干轮（格式「用户：… / 助手：…」）
     */
    public Answer answer(String question, String houseProfile, List<String> history) {
        long start = System.currentTimeMillis();
        List<String> ctx = history == null ? List.of() : history;
        String searchQuery = retrievalQuery(question, ctx);
        // 语义缓存：相似问题命中则直接返回历史答案（含溯源快照），跳过检索与生成。
        // 带房屋档案 / 带多轮上下文的问题口径与通用问题不同，必须绕开缓存，防止串味
        SemanticCache.Lookup cached = (houseProfile == null && ctx.isEmpty())
                ? semanticCache.lookup(searchQuery) : null;
        if (cached != null && cached.entry() != null) {
            SemanticCache.Entry e = cached.entry();
            return new Answer(e.answer(), e.model(), System.currentTimeMillis() - start,
                    e.sources(), 0, 0, true);
        }
        List<RetrievalHit> hits = hybridRetriever.retrieve(searchQuery);
        if (hits.isEmpty()) {
            return new Answer(NO_CONTEXT_ANSWER, "none", System.currentTimeMillis() - start, List.of(), 0, 0);
        }

        Prompt prompt = buildUserPrompt(question, hits, houseProfile, ctx);
        try {
            ChatResponse response = chatClient.prompt()
                    .system(systemPrompt)
                    .user(prompt.text())
                    .call()
                    .chatResponse();
            String text = response == null || response.getResult() == null
                    ? "" : response.getResult().getOutput().getText();
            if (text == null || text.isBlank()) {
                throw new BizException(ResultCode.MODEL_SERVICE_ERROR, "大模型返回内容为空");
            }
            int promptTokens = 0;
            int completionTokens = 0;
            try {
                if (response.getMetadata() != null && response.getMetadata().getUsage() != null) {
                    Integer p = response.getMetadata().getUsage().getPromptTokens();
                    Integer c = response.getMetadata().getUsage().getCompletionTokens();
                    promptTokens = p == null ? 0 : p;
                    completionTokens = c == null ? 0 : c;
                }
            } catch (Exception ignore) {
                // 部分兼容端点不返回 usage，忽略即可
            }
            long cost = System.currentTimeMillis() - start;
            // 引用校验：模型可能编出不存在的编号（如只给 6 条资料却写 [9]），
            // 这类编号在前端无法跳转，会破坏"可溯源"的可信度，必须后处理兜底。
            CitationSanitizer.Result safe = CitationSanitizer.sanitize(text.trim(), prompt.cited());
            if (safe.removed() > 0) {
                log.warn("回答含 {} 处越界引用编号，已清理（本次有效资料 {} 条）", safe.removed(), prompt.cited());
            }
            log.info("RAG 问答完成: 命中 {} 条, 耗时 {}ms, tokens={}/{}", hits.size(), cost, promptTokens, completionTokens);
            // 带房屋档案的回答口径与通用答案不同，不写缓存；cached 为 null 时跳过
            if (cached != null) {
                semanticCache.store(searchQuery, cached.vector(), safe.text(), modelName, hits);
            }
            return new Answer(safe.text(), modelName, cost, hits, promptTokens, completionTokens);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("调用 Qwen 失败", e);
            throw new BizException(ResultCode.MODEL_SERVICE_ERROR, "大模型服务暂时不可用：" + e.getMessage());
        }
    }

    /**
     * 流式回答：检索与提示词组装不变，生成阶段改为逐 token 回调，
     * 由上层（SSE 控制器）推给前端打字机渲染。
     *
     * <p>引用清洗与星号清理在<b>全文收集完成后</b>统一执行，最终干净文本
     * 通过返回值交给"done"事件；已经推出去的 delta 可能含未清洗片段，
     * 前端以 done 事件的文本为准覆盖显示。</p>
     *
     * @param onSources 检索完成后回调（含排序后的命中列表，供前端提前展示溯源面板）
     * @param onDelta   每收到一段生成文本回调一次
     */
    public Answer streamAnswer(String question,
                               java.util.function.Consumer<List<RetrievalHit>> onSources,
                               java.util.function.Consumer<String> onDelta) {
        return streamAnswer(question, null, List.of(), onSources, onDelta);
    }

    /**
     * 流式回答（带房屋档案上下文），语义缓存规则与非流式一致：带档案不入缓存。
     */
    public Answer streamAnswer(String question, String houseProfile,
                               java.util.function.Consumer<List<RetrievalHit>> onSources,
                               java.util.function.Consumer<String> onDelta) {
        return streamAnswer(question, houseProfile, List.of(), onSources, onDelta);
    }

    /** 流式 + 多轮上下文（V2.7 / C-01），缓存规则与非流式完全一致 */
    public Answer streamAnswer(String question, String houseProfile, List<String> history,
                               java.util.function.Consumer<List<RetrievalHit>> onSources,
                               java.util.function.Consumer<String> onDelta) {
        long start = System.currentTimeMillis();
        List<String> ctx = history == null ? List.of() : history;
        String searchQuery = retrievalQuery(question, ctx);
        // 语义缓存命中：溯源面板照常推送，答案一次性给全（无 delta），秒回
        SemanticCache.Lookup cached = (houseProfile == null && ctx.isEmpty())
                ? semanticCache.lookup(searchQuery) : null;
        if (cached != null && cached.entry() != null) {
            SemanticCache.Entry e = cached.entry();
            if (onSources != null) {
                onSources.accept(e.sources());
            }
            return new Answer(e.answer(), e.model(), System.currentTimeMillis() - start,
                    e.sources(), 0, 0, true);
        }
        List<RetrievalHit> hits = hybridRetriever.retrieve(searchQuery);
        if (onSources != null) {
            onSources.accept(hits);
        }
        if (hits.isEmpty()) {
            return new Answer(NO_CONTEXT_ANSWER, "none", System.currentTimeMillis() - start, List.of(), 0, 0);
        }

        Prompt prompt = buildUserPrompt(question, hits, houseProfile, ctx);
        StringBuilder buf = new StringBuilder();
        try {
            chatClient.prompt()
                    .system(systemPrompt)
                    .user(prompt.text())
                    .stream()
                    .content()
                    .doOnNext(t -> {
                        buf.append(t);
                        if (onDelta != null) {
                            onDelta.accept(t);
                        }
                    })
                    .blockLast(java.time.Duration.ofSeconds(150));
            String text = buf.toString().trim();
            if (text.isBlank()) {
                throw new BizException(ResultCode.MODEL_SERVICE_ERROR, "大模型返回内容为空");
            }
            CitationSanitizer.Result safe = CitationSanitizer.sanitize(text, prompt.cited());
            if (safe.removed() > 0) {
                log.warn("回答含 {} 处越界引用编号，已清理（本次有效资料 {} 条）", safe.removed(), prompt.cited());
            }
            long cost = System.currentTimeMillis() - start;
            log.info("RAG 流式问答完成: 命中 {} 条, 耗时 {}ms", hits.size(), cost);
            // 流式响应多数兼容端点不回传 usage，token 统计记 0，不影响成本可观测主线
            if (cached != null) {
                semanticCache.store(searchQuery, cached.vector(), safe.text(), modelName, hits);
            }
            return new Answer(safe.text(), modelName, cost, hits, 0, 0);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("调用大模型(流式)失败", e);
            throw new BizException(ResultCode.MODEL_SERVICE_ERROR, "大模型服务暂时不可用：" + e.getMessage());
        }
    }

    /**
     * 检索用查询：开启改写时先把口语问题转成规范术语。
     *
     * <p>只影响检索，不影响展示与提示词（模型看到的仍是用户原话，回答语气不变）。
     * 改写失败静默降级用原问题，检索质量退化为不开改写的水平，不能拖垮问答。</p>
     */
    private String retrievalQuery(String question, List<String> history) {
        boolean multiTurn = history != null && !history.isEmpty();
        // 多轮时即使关闭了查询改写，也要跑一次指代消解，否则"那地下室呢"会检索到错误主题
        if ((!properties.rag().queryRewrite() && !multiTurn) || question.length() > 200) {
            return question;
        }
        try {
            String userText = multiTurn
                    ? "【对话历史】\n" + String.join("\n", history)
                    + "\n\n【当前问题】\n" + question
                    : question;
            String rewritten = chatClient.prompt()
                    .system("""
                            你是检索查询改写器。把用户的装修口语化问题改写为更利于规范文档检索的查询：
                            - 口语转规范术语（如"洗澡那片墙"→"淋浴区墙面"）
                            - 补全省略的主语与场景（如"做多高"→"防水层上翻高度"）
                            - 若提供【对话历史】且当前问题含"它/这个/那/刚才/呢/还有"等指代，
                              必须结合历史把主题补完整（先问"屋面防水"再问"那地下室呢"→"地下防水 规范要求"）
                            - 保留所有数值与意图，不要回答问题
                            - 问题已经足够规范时原样返回
                            只输出改写后的查询，不要任何解释。""")
                    .user(userText)
                    .call()
                    .content();
            if (rewritten != null && !rewritten.isBlank() && rewritten.length() < 300) {
                log.info("查询改写: {} -> {}", abbreviateQ(question), abbreviateQ(rewritten.trim()));
                return rewritten.trim();
            }
        } catch (Exception e) {
            log.warn("查询改写失败，用原问题检索: {}", e.getMessage());
        }
        return question;
    }

    private static String abbreviateQ(String s) {
        return s.length() <= 60 ? s : s.substring(0, 60) + "…";
    }

    /**
     * 组装好的提示词 + 实际注入的资料条数。
     *
     * <p>{@code cited} 是真正拼进提示词的条数（可能因长度上限少于命中数），
     * 它同时是合法引用编号的上界，用于后处理清理越界编号。</p>
     */
    private record Prompt(String text, int cited) {
    }

    /**
     * 组装用户提示词：把检索片段编号后注入，并限制总长度。
     *
     * <p>编号顺序即最终引用序号，前端溯源面板按同一序号展示，保证 [n] 与"第 n 条参考资料"严格对应。
     * 房屋档案（可选）以"用户档案"段落注入，要求模型结合房屋情况给针对性建议，仍受引用编号约束。</p>
     */
    private Prompt buildUserPrompt(String question, List<RetrievalHit> hits, String houseProfile,
                                   List<String> history) {
        int maxChars = properties.rag().maxContextChars();
        // 先算出在长度上限内真正能放下的资料块，再写编号范围提示：
        // 模型知道"只有 1~N"，编造越界编号的概率会明显下降（实测 [9] 这类输出基本消失）。
        List<String> blocks = new ArrayList<>();
        int used = 0;
        int index = 0;
        for (RetrievalHit hit : hits) {
            String block = "[" + (index + 1) + "] 《" + safe(hit.docTitle()) + "》"
                    + (hit.docNo() == null || hit.docNo().isBlank() ? "" : "（" + hit.docNo() + "）")
                    + "\n" + hit.content().trim() + "\n\n";
            if (used + block.length() > maxChars) {
                break;
            }
            blocks.add(block);
            used += block.length();
            index++;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("【参考资料】（共 ").append(index).append(" 条，编号 1~").append(index)
                .append("；引用时只能使用该范围内的编号）\n");
        blocks.forEach(sb::append);
        if (history != null && !history.isEmpty()) {
            // 历史只帮助理解指代，明确声明不能当依据，避免模型把上一轮自己的话当作规范条文
            sb.append("【对话历史】（仅用于理解指代与话题延续，不能作为规范依据）\n")
                    .append(String.join("\n", history)).append("\n\n");
        }
        if (houseProfile != null && !houseProfile.isBlank()) {
            sb.append("【用户房屋档案】\n").append(houseProfile)
                    .append("\n回答时请结合该房屋情况给出针对性建议，仍然必须依据参考资料并标注 [n] 引用编号。\n\n");
        }
        sb.append("【用户问题】\n").append(question).append("\n\n");
        sb.append("请依据上述参考资料作答，并在结论后标注引用序号，例如 [1]。");
        return new Prompt(sb.toString(), index);
    }

    private static String safe(String value) {
        return value == null || value.isBlank() ? "未命名文档" : value;
    }
}
