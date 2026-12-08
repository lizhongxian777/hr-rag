package com.hrrag.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 联网热点问答模式：搜索互联网热门回答 → 抽取正文 → 大模型汇总并标注来源链接。
 *
 * <p><b>与国标溯源模式的边界（这是系统的核心卖点，必须让用户分得清）：</b>
 * <ul>
 *   <li>国标模式：答案只来自本知识库的国标/行标原文，可回查条文 —— <b>权威、可溯源</b>；</li>
 *   <li>联网模式：答案是互联网公开观点的汇总，附来源网页链接 —— <b>信息新、覆盖广，但不保证权威</b>，
 *       系统强制模型在回答开头声明"非国家标准，仅供参考"。</li>
 * </ul>
 * 两种模式的回答在会话里用模型名区分（国标 qwen/deepseek，联网 hot-web），
 * 前端按此显示模式徽标与提示条。</p>
 *
 * <p><b>工程取舍：</b>联网结果随时间变化，<b>不写入语义缓存</b>（qa_cache）；
 * 检索不到任何网页时返回固定说明话术，不编造。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HotAnswerService {

    /** 联网模式固定模型标记：前端据此渲染"联网热点"徽标 */
    public static final String HOT_MODEL = "hot-web";

    /** 联网检索不到可用网页时的固定回复 */
    private static final String NO_HOT_RESULT =
            "未能从互联网检索到与该问题相关的有效回答。建议：\n"
                    + "1. 换一种说法重试（口语问题搜索引擎可能识别不好）；\n"
                    + "2. 切换回「国标溯源」模式，查询知识库中的国家规范原文。";

    /** 每页正文注入提示词的上限（字符），控制 token 成本 */
    private static final int PAGE_CHARS = 2500;

    private final WebSearchClient webSearchClient;
    private final ChatModel chatModel;
    private final ObjectMapper objectMapper;

    /**
     * 联网热点回答（支持流式）。
     *
     * <p>流程：LLM 生成搜索词 → 三引擎搜索 → 抓 top5 网页正文 → LLM 流式汇总。
     * {@code onSources} 在网页抓完后回调（前端先展示来源链接面板），随后逐段推送生成文本。</p>
     */
    public RagQaService.Answer answer(String question,
                                      java.util.function.Consumer<List<RetrievalHit>> onSources,
                                      java.util.function.Consumer<String> onDelta) {
        long start = System.currentTimeMillis();
        ChatClient client = ChatClient.builder(chatModel).build();

        // ① 搜索词：一次轻量 LLM 调用，失败降级用原问题
        List<String> queries = buildQueries(client, question);

        // ② 搜索聚合候选
        Set<String> seen = new HashSet<>();
        List<WebSearchClient.WebResult> candidates = new ArrayList<>();
        for (String query : queries) {
            for (WebSearchClient.WebResult r : webSearchClient.search(query, 10)) {
                if (seen.add(r.url().split("#")[0])) {
                    candidates.add(r);
                }
            }
        }

        // ③ 抓正文（最多 5 页）
        List<WebSearchClient.PageText> pages = new ArrayList<>();
        List<WebSearchClient.WebResult> usedResults = new ArrayList<>();
        for (WebSearchClient.WebResult candidate : candidates) {
            if (pages.size() >= 5) {
                break;
            }
            WebSearchClient.PageText page = webSearchClient.fetchText(candidate.url());
            if (page != null) {
                pages.add(page);
                usedResults.add(candidate);
            }
        }
        if (pages.isEmpty()) {
            if (onSources != null) {
                onSources.accept(List.of());
            }
            return new RagQaService.Answer(NO_HOT_RESULT, HOT_MODEL,
                    System.currentTimeMillis() - start, List.of(), 0, 0);
        }

        // 来源（联网模式溯源=网页链接）：提前回调，前端先渲染
        List<RetrievalHit> sources = new ArrayList<>();
        for (int i = 0; i < pages.size(); i++) {
            WebSearchClient.PageText p = pages.get(i);
            sources.add(new RetrievalHit(null, null, p.title(), host(p.url()),
                    snippetOf(p, usedResults.get(i)), 1.0, "web", p.url()));
        }
        if (onSources != null) {
            onSources.accept(sources);
        }

        // ④ 组装带编号的网页上下文
        StringBuilder context = new StringBuilder();
        for (int i = 0; i < pages.size(); i++) {
            WebSearchClient.PageText p = pages.get(i);
            String body = p.text();
            if (body.length() > PAGE_CHARS) {
                body = body.substring(0, PAGE_CHARS);
            }
            context.append("[").append(i + 1).append("] 《").append(p.title()).append("》（")
                    .append(p.url()).append("）\n").append(body).append("\n\n");
        }

        // ⑤ 流式汇总
        StringBuilder buf = new StringBuilder();
        client.prompt()
                .system("""
                        你是家装领域的问答助手。下面给你若干互联网网页的正文节选，请汇总互联网上的热门观点回答用户问题。
                        硬性要求：
                        1. 回答的第一行必须是：【互联网观点汇总】以下内容来自互联网公开回答，仅供参考，非国家标准；
                        2. 综合多个来源的主流观点，按要点组织，重要结论后标注 [n] 引用编号（n 只能在 1~%d 内）；
                        3. 各来源观点冲突时如实指出分歧，不要替读者拍板；
                        4. 涉及施工工艺、验收标准等严肃话题时，提醒用户以国家标准为准，可切换国标溯源模式查询；
                        5. 网页内容没有覆盖问题时不编造，如实说明互联网上暂无相关讨论。
                        """.formatted(pages.size()))
                .user(context + "【用户问题】\n" + question)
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
            throw new IllegalStateException("大模型返回内容为空");
        }
        // 越界引用清理：与国标模式同一套后处理，[n] 超出范围的一律剔除
        CitationSanitizer.Result safe = CitationSanitizer.sanitize(text, pages.size());
        long cost = System.currentTimeMillis() - start;
        log.info("联网热点问答完成：来源 {} 页，搜索词 {}，耗时 {}ms", pages.size(), queries, cost);
        return new RagQaService.Answer(safe.text(), HOT_MODEL, cost, sources, 0, 0);
    }

    /** 非流式入口（"我的房屋"等场景暂未用到，保留接口对称性） */
    public RagQaService.Answer answer(String question) {
        return answer(question, null, null);
    }

    /* ------------------------------ 私有 ------------------------------ */

    /** LLM 把口语问题转成 1~2 条搜索词；失败降级用原问题 */
    private List<String> buildQueries(ChatClient client, String question) {
        try {
            String json = client.prompt()
                    .system("""
                            把用户的装修问题改写成适合搜索引擎的查询词，输出纯 JSON（不要代码块）：
                            {"queries": ["查询词1", "查询词2"]}
                            约束：1~2 条，中文，保留关键工艺与部位词，可加"经验 装修"等利于搜到讨论帖的后缀。只输出 JSON。""")
                    .user(question)
                    .call().content();
            JsonNode node = objectMapper.readTree(stripFences(json));
            List<String> queries = new ArrayList<>();
            node.path("queries").forEach(q -> {
                String s = q.asText().trim();
                if (StringUtils.hasText(s) && queries.size() < 2) {
                    queries.add(s);
                }
            });
            if (!queries.isEmpty()) {
                return queries;
            }
        } catch (Exception e) {
            log.warn("联网模式搜索词生成失败，用原问题: {}", e.getMessage());
        }
        return List.of(question);
    }

    /** 来源摘要：优先搜索结果的摘要，取不到用正文前 200 字 */
    private static String snippetOf(WebSearchClient.PageText page, WebSearchClient.WebResult result) {
        String s = result != null ? result.snippet() : null;
        if (!StringUtils.hasText(s)) {
            s = page.text().length() > 200 ? page.text().substring(0, 200) : page.text();
        }
        return s.length() > 300 ? s.substring(0, 300) : s;
    }

    private static String stripFences(String text) {
        String t = text.trim();
        if (t.startsWith("```")) {
            t = t.replaceFirst("^```[a-zA-Z]*\\n?", "");
            int fence = t.lastIndexOf("```");
            if (fence >= 0) {
                t = t.substring(0, fence);
            }
        }
        int start = t.indexOf('{');
        int end = t.lastIndexOf('}');
        if (start >= 0 && end > start) {
            t = t.substring(start, end + 1);
        }
        return t.trim();
    }

    private static String host(String url) {
        try {
            String h = URI.create(url).getHost();
            return h == null ? url : h.replaceFirst("^www\\.", "");
        } catch (Exception e) {
            return "";
        }
    }
}
