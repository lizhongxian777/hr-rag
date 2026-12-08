package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hrrag.common.BizException;
import com.hrrag.common.PageResult;
import com.hrrag.common.ResultCode;
import com.hrrag.dto.Requests;
import com.hrrag.entity.ChatMessage;
import com.hrrag.entity.ChatMessageSource;
import com.hrrag.entity.ChatSession;
import com.hrrag.mapper.ChatMessageMapper;
import com.hrrag.mapper.ChatMessageSourceMapper;
import com.hrrag.mapper.ChatSessionMapper;
import com.hrrag.rag.FollowUpAdvisor;
import com.hrrag.rag.HotAnswerService;
import com.hrrag.rag.RagQaService;
import com.hrrag.rag.RetrievalHit;
import com.hrrag.rag.skill.SkillRegistry;
import com.hrrag.security.LoginUser;
import com.hrrag.security.SecurityUtils;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 会话与问答服务：负责"持久化"这一层，RAG 检索与生成委托给 {@link RagQaService}。
 *
 * <p>分层原因：RAG 引擎应可独立做离线评测（不落库），会话管理关注用户维度的数据隔离，
 * 两者职责不同，拆开后也更便于单元测试。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final ChatMessageSourceMapper sourceMapper;
    private final RagQaService ragQaService;
    private final HotAnswerService hotAnswerService;
    private final HouseService houseService;
    private final UserService userService;
    /** 追问建议生成（规则模板，不额外调用大模型） */
    private final FollowUpAdvisor followUpAdvisor;
    /** 用于追问建议的 JSON 序列化/反序列化 */
    private final ObjectMapper objectMapper;
    /** V2.7：问答下方「已识别技能」卡片（纯规则，不调用大模型、不改回答正文） */
    private final SkillRegistry skillRegistry;
    /** V2.8：回答下方的场景商品匹配（纯规则，拒答 / 售后类不挂） */
    private final ProductService productService;
    /** V2.8：业主需求的脱敏日聚合（旁路，失败不影响问答） */
    private final DemandSignalService demandSignalService;

    /** 注入提示词的历史轮数（一轮 = 用户 + 助手两条） */
    private static final int HISTORY_ROUNDS = 3;

    /* ------------------------------ 会话 ------------------------------ */

    public List<Views.SessionView> mySessions(String keyword) {
        Long userId = SecurityUtils.currentUserId();
        List<ChatSession> sessions = sessionMapper.selectList(Wrappers.<ChatSession>lambdaQuery()
                .eq(ChatSession::getUserId, userId)
                .like(StringUtils.hasText(keyword), ChatSession::getTitle, keyword)
                .orderByDesc(ChatSession::getLastTime)
                .orderByDesc(ChatSession::getId)
                .last("LIMIT 100"));
        return sessions.stream()
                .map(s -> new Views.SessionView(s.getId(), s.getUserId(), null, s.getTitle(),
                        s.getMessageCount(), s.getLastTime(), s.getCreateTime()))
                .toList();
    }

    public Long createSession(String title) {
        ChatSession session = new ChatSession();
        session.setUserId(SecurityUtils.currentUserId());
        session.setTitle(StringUtils.hasText(title) ? title : "新的咨询");
        session.setMessageCount(0);
        session.setLastTime(LocalDateTime.now());
        sessionMapper.insert(session);
        return session.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteSession(Long id) {
        ChatSession session = requireSession(id);
        LoginUser user = SecurityUtils.currentUser();
        if (!user.isAdmin() && !Objects.equals(session.getUserId(), user.getId())) {
            throw new BizException(ResultCode.FORBIDDEN);
        }
        List<ChatMessage> messages = messageMapper.selectList(
                Wrappers.<ChatMessage>lambdaQuery().eq(ChatMessage::getSessionId, id));
        if (!messages.isEmpty()) {
            List<Long> ids = messages.stream().map(ChatMessage::getId).toList();
            sourceMapper.delete(Wrappers.<ChatMessageSource>lambdaQuery()
                    .in(ChatMessageSource::getMessageId, ids));
            messageMapper.delete(Wrappers.<ChatMessage>lambdaQuery().eq(ChatMessage::getSessionId, id));
        }
        sessionMapper.deleteById(id);
    }

    /** 会话消息（含溯源），前端进入会话时一次性拉取 */
    public List<Views.MessageView> messages(Long sessionId) {
        ChatSession session = requireSession(sessionId);
        LoginUser user = SecurityUtils.currentUser();
        if (!user.isAdmin() && !Objects.equals(session.getUserId(), user.getId())) {
            throw new BizException(ResultCode.FORBIDDEN);
        }
        List<ChatMessage> messages = messageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSessionId, sessionId).orderByAsc(ChatMessage::getId));
        return toViews(messages);
    }

    /* ------------------------------ 问答 ------------------------------ */

    /**
     * 提问：落库用户消息 → RAG 生成 → 落库回答与溯源。
     *
     * <p><b>为什么不加事务：</b>大模型调用耗时 2–8s，若包在事务里会长时间占用数据库连接，
     * 高并发下容易把连接池打满。这里每次写入独立提交，问答链路以"可用性优先"，
     * 即使回答落库失败，用户的提问记录仍然保留，便于排查。</p>
     *
     * @param req 会话 ID（为空则自动新建）与问题
     */
    public Views.AnswerView ask(Requests.AskReq req) {
        LoginUser user = SecurityUtils.currentUser();
        Prepared prepared = prepare(req, user);
        List<String> history = historyOf(prepared.session().getId());
        RagQaService.Answer answer = generate(req, user, false, null, null, history);
        return persist(prepared, answer);
    }

    /**
     * 流式提问：检索/生成的中间结果通过回调实时抛出（供 SSE 推流），
     * 落库逻辑与非流式完全一致 —— 两种入口最终产生同一份数据。
     *
     * <p>注意必须显式传 {@code user}：SSE 异步线程不持有 SecurityContext，
     * 不能在异步回调里再取当前登录人。</p>
     */
    public Views.AnswerView askStream(Requests.AskReq req, LoginUser user,
                                      java.util.function.Consumer<List<RetrievalHit>> onSources,
                                      java.util.function.Consumer<String> onDelta) {
        Prepared prepared = prepare(req, user);
        List<String> history = historyOf(prepared.session().getId());
        RagQaService.Answer answer = generate(req, user, true, onSources, onDelta, history);
        return persist(prepared, answer);
    }

    /**
     * 按请求选择问答引擎（V2.5 双模式路由）：
     * <ul>
     *   <li>{@code mode=hot}：联网热点模式——搜索互联网热门回答并汇总，溯源是网页链接；</li>
     *   <li>默认：国标溯源模式——本知识库 RAG 链路；开启 useHouse 时把房屋档案注入提示词。</li>
     * </ul>
     *
     * <p>V2.7：国标模式额外注入最近 {@value #HISTORY_ROUNDS} 轮对话历史用于指代消解；
     * 联网热点模式仍不带历史（网页观点随时在变，缓存与上下文都会误导）。</p>
     */
    private RagQaService.Answer generate(Requests.AskReq req, LoginUser user, boolean streaming,
                                        java.util.function.Consumer<List<RetrievalHit>> onSources,
                                        java.util.function.Consumer<String> onDelta,
                                        List<String> history) {
        String question = req.question().trim();
        List<String> ctx = history == null ? List.of() : history;
        if ("hot".equalsIgnoreCase(req.mode())) {
            // 联网模式不走房屋档案、历史上下文与语义缓存：互联网观点随时在变，缓存必然误导
            return hotAnswerService.answer(question, onSources, onDelta);
        }
        String houseProfile = Boolean.TRUE.equals(req.useHouse())
                ? houseService.contextFor(user.getId()) : null;
        return streaming
                ? ragQaService.streamAnswer(question, houseProfile, ctx, onSources, onDelta)
                : ragQaService.answer(question, houseProfile, ctx);
    }

    /** 一次提问的前置状态：已就绪的会话 + 已落库的提问消息 */
    private record Prepared(ChatSession session, LoginUser user, String question) {
    }

    /** 建会话（或校验归属）并落库用户提问 */
    private Prepared prepare(Requests.AskReq req, LoginUser user) {
        ChatSession session = req.sessionId() == null ? null : requireSession(req.sessionId());
        if (session != null && !Objects.equals(session.getUserId(), user.getId())) {
            throw new BizException(ResultCode.FORBIDDEN);
        }
        if (session == null) {
            session = new ChatSession();
            session.setUserId(user.getId());
            session.setTitle(abbreviate(req.question(), 30));
            session.setMessageCount(0);
            session.setLastTime(LocalDateTime.now());
            sessionMapper.insert(session);
        }
        ChatMessage question = new ChatMessage();
        question.setSessionId(session.getId());
        question.setUserId(user.getId());
        question.setRole("user");
        question.setContent(req.question().trim());
        messageMapper.insert(question);
        return new Prepared(session, user, req.question().trim());
    }

    /** 保存回答与溯源快照，返回给前端的聚合视图 */
    private Views.AnswerView persist(Prepared prepared, RagQaService.Answer answer) {
        ChatSession session = prepared.session();
        // V2.8：把本次提问归类成脱敏需求信号（旁路统计，内部已吞异常）
        demandSignalService.record(prepared.question());
        // 生成本轮追问建议：纯规则计算（毫秒级），不增加模型调用成本。
        // 联网热点模式的来源是网页（无标准号），不参与"顺着标准继续问"的模板
        List<String> suggestions = followUpAdvisor.suggest(prepared.question(),
                answer.sources().stream().filter(h -> !"web".equals(h.source())).toList());

        ChatMessage reply = new ChatMessage();
        reply.setSessionId(session.getId());
        reply.setUserId(prepared.user().getId());
        reply.setRole("assistant");
        reply.setContent(answer.text());
        reply.setModel(answer.model());
        reply.setLatencyMs(answer.latencyMs());
        reply.setPromptTokens(answer.promptTokens());
        reply.setCompletionTokens(answer.completionTokens());
        reply.setSuggestions(toJson(suggestions));
        boolean noHit = answer.sources().isEmpty();
        reply.setNoHit(noHit ? 1 : 0);
        reply.setRecallJson(recallJson(answer.sources()));
        messageMapper.insert(reply);

        List<Views.SourceView> sources = new ArrayList<>();
        List<RetrievalHit> hits = answer.sources();
        for (int i = 0; i < hits.size(); i++) {
            RetrievalHit hit = hits.get(i);
            ChatMessageSource source = new ChatMessageSource();
            source.setMessageId(reply.getId());
            source.setChunkId(hit.chunkId());
            source.setDocId(hit.docId());
            source.setDocTitle(hit.docTitle());
            source.setDocNo(hit.docNo());
            source.setSnippet(truncate(hit.content(), 800));
            source.setScore(BigDecimal.valueOf(Math.round(hit.score() * 1_000_000) / 1_000_000.0));
            source.setRankNo(i + 1);
            // 联网热点模式的溯源是网页链接；国标模式为空
            source.setSourceUrl(hit.url());
            sourceMapper.insert(source);

            sources.add(new Views.SourceView(i + 1, hit.chunkId(), hit.docId(), hit.docTitle(),
                    hit.docNo(), source.getSnippet(), source.getScore(), hit.url()));
        }

        sessionMapper.increaseMessageCount(session.getId(), 2);
        // V2.7：仅国标溯源模式给技能卡片；联网热点回答不带知识库依据，不推荐技能；
        // 拒答（noHit）也不推荐，避免把「没查到」引导成一份看似专业的报告
        Views.SkillCard card = null;
        if (!"hot-web".equals(answer.model()) && !noHit) {
            SkillRegistry.Detection d = skillRegistry.detect(prepared.question());
            if (d != null) {
                card = new Views.SkillCard(d.code(), d.name(), d.reason(), d.confidence(), prepared.question());
            }
        }
        // V2.8：仅国标溯源且有命中时按场景匹配商品，与 sources 分离、明确非国标依据
        List<Views.ProductCard> products = productService.match(prepared.question(), answer.model(), noHit);
        return new Views.AnswerView(session.getId(), reply.getId(), answer.text(), answer.model(),
                answer.latencyMs(), sources, suggestions, noHit, answer.cached(), card, products);
    }

    /* ------------------------------ 后台查询 ------------------------------ */

    /** 管理员分页查询全部会话 */
    public PageResult<Views.SessionView> adminSessions(long current, long size, String keyword, Long userId) {
        Page<ChatSession> page = sessionMapper.selectPage(new Page<>(current, size),
                Wrappers.<ChatSession>lambdaQuery()
                        .eq(userId != null, ChatSession::getUserId, userId)
                        .like(StringUtils.hasText(keyword), ChatSession::getTitle, keyword)
                        .orderByDesc(ChatSession::getLastTime));
        List<Long> userIds = page.getRecords().stream().map(ChatSession::getUserId).distinct().toList();
        Map<Long, String> nameMap = userService.usernameMap(userIds);
        return PageResult.of(page, s -> new Views.SessionView(s.getId(), s.getUserId(),
                nameMap.getOrDefault(s.getUserId(), "已删除用户"), s.getTitle(), s.getMessageCount(),
                s.getLastTime(), s.getCreateTime()));
    }

    /** 管理员查看指定会话的消息 */
    public List<Views.MessageView> adminMessages(Long sessionId) {
        requireSession(sessionId);
        List<ChatMessage> messages = messageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSessionId, sessionId).orderByAsc(ChatMessage::getId));
        return toViews(messages);
    }

    /* ------------------------------ 私有方法 ------------------------------ */

    private List<Views.MessageView> toViews(List<ChatMessage> messages) {
        if (messages.isEmpty()) {
            return List.of();
        }
        List<Long> ids = messages.stream().map(ChatMessage::getId).toList();
        List<ChatMessageSource> allSources = sourceMapper.selectList(Wrappers.<ChatMessageSource>lambdaQuery()
                .in(ChatMessageSource::getMessageId, ids).orderByAsc(ChatMessageSource::getRankNo));
        Map<Long, List<Views.SourceView>> sourceMap = new HashMap<>();
        for (ChatMessageSource s : allSources) {
            sourceMap.computeIfAbsent(s.getMessageId(), k -> new ArrayList<>())
                    .add(new Views.SourceView(s.getRankNo(), s.getChunkId(), s.getDocId(), s.getDocTitle(),
                            s.getDocNo(), s.getSnippet(), s.getScore(), s.getSourceUrl()));
        }
        return messages.stream()
                .map(m -> new Views.MessageView(m.getId(), m.getRole(), m.getContent(), m.getModel(),
                        m.getLatencyMs(), m.getCreateTime(), sourceMap.getOrDefault(m.getId(), List.of()),
                        fromJson(m.getSuggestions()), Integer.valueOf(1).equals(m.getNoHit())))
                .toList();
    }

    /**
     * 组装多轮对话历史（V2.7 / C-01）。
     *
     * <p>{@link #prepare} 已经把本轮提问落库，所以要先去掉最后一条；
     * 答案只取前 300 字，避免把上一轮长回答整段塞进提示词撑爆上下文。
     * 历史仅用于理解指代，RagQaService 会在提示词里明确标注「不能作为规范依据」。</p>
     */
    private List<String> historyOf(Long sessionId) {
        if (sessionId == null) {
            return List.of();
        }
        List<ChatMessage> all = messagesOf(sessionId);
        if (all.size() <= 1) {
            return List.of();
        }
        int max = HISTORY_ROUNDS * 2;
        List<ChatMessage> prior = all.subList(0, all.size() - 1);
        if (prior.size() > max) {
            prior = prior.subList(prior.size() - max, prior.size());
        }
        List<String> out = new ArrayList<>();
        for (ChatMessage m : prior) {
            String content = m.getContent() == null ? "" : m.getContent().replaceAll("\\s+", " ").trim();
            if (content.length() > 300) {
                content = content.substring(0, 300) + "…";
            }
            if (!content.isEmpty()) {
                out.add(("user".equals(m.getRole()) ? "用户：" : "助手：") + content);
            }
        }
        return out;
    }

    /**
     * 召回明细快照：只留定位与排序所需字段（chunkId / 文档 / 分数 / 序号），
     * 不存正文 —— 正文已经在 chat_message_source 里，重复存只会把库撑大。
     */
    private String recallJson(List<RetrievalHit> hits) {
        if (CollectionUtils.isEmpty(hits)) {
            return null;
        }
        try {
            List<Map<String, Object>> list = new ArrayList<>();
            int rank = 0;
            for (RetrievalHit hit : hits) {
                Map<String, Object> item = new HashMap<>();
                item.put("rankNo", ++rank);
                item.put("chunkId", hit.chunkId());
                item.put("docId", hit.docId());
                item.put("docNo", hit.docNo());
                item.put("score", Math.round(hit.score() * 1_000_000) / 1_000_000.0);
                list.add(item);
            }
            return objectMapper.writeValueAsString(list);
        } catch (Exception e) {
            log.warn("召回明细序列化失败：{}", e.getMessage());
            return null;
        }
    }

    /** 追问建议序列化：数组很短（≤3 条），失败时降级为空，不影响问答主流程 */
    private String toJson(List<String> suggestions) {
        if (CollectionUtils.isEmpty(suggestions)) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(suggestions);
        } catch (Exception e) {
            log.warn("追问建议序列化失败：{}", e.getMessage());
            return null;
        }
    }

    /** 追问建议反序列化：历史数据可能为空或格式异常，统一降级为空列表 */
    private List<String> fromJson(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            log.warn("追问建议解析失败：{}", e.getMessage());
            return List.of();
        }
    }

    private ChatSession requireSession(Long id) {
        ChatSession session = sessionMapper.selectById(id);
        if (session == null) {
            throw new BizException(ResultCode.NOT_FOUND, "会话不存在");
        }
        return session;
    }

    private static String abbreviate(String text, int max) {
        if (!StringUtils.hasText(text)) {
            return "新的咨询";
        }
        String flat = text.replaceAll("\\s+", " ").trim();
        return flat.length() <= max ? flat : flat.substring(0, max) + "…";
    }

    private static String truncate(String text, int max) {
        if (!StringUtils.hasText(text)) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    /** 供统计模块使用 */
    public long countMessages() {
        Long count = messageMapper.selectCount(Wrappers.<ChatMessage>lambdaQuery().eq(ChatMessage::getRole, "assistant"));
        return count == null ? 0 : count;
    }

    public List<ChatMessageSource> sourcesOf(Long messageId) {
        if (messageId == null) {
            return List.of();
        }
        return sourceMapper.selectList(Wrappers.<ChatMessageSource>lambdaQuery()
                .eq(ChatMessageSource::getMessageId, messageId).orderByAsc(ChatMessageSource::getRankNo));
    }

    public boolean hasMessages(Long sessionId) {
        Long count = messageMapper.selectCount(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSessionId, sessionId));
        return count != null && count > 0;
    }

    public List<ChatMessage> messagesOf(Long sessionId) {
        return messageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSessionId, sessionId).orderByAsc(ChatMessage::getId));
    }

    public List<Views.SessionView> recentSessions(int limit) {
        List<ChatSession> list = sessionMapper.selectList(Wrappers.<ChatSession>lambdaQuery()
                .orderByDesc(ChatSession::getLastTime).last("LIMIT " + Math.max(1, limit)));
        return list.stream().map(s -> new Views.SessionView(s.getId(), s.getUserId(), null, s.getTitle(),
                s.getMessageCount(), s.getLastTime(), s.getCreateTime())).toList();
    }

    public List<Views.SessionView> mapSessions(List<ChatSession> sessions, Map<Long, String> usernames) {
        if (CollectionUtils.isEmpty(sessions)) {
            return List.of();
        }
        return sessions.stream().map(s -> new Views.SessionView(s.getId(), s.getUserId(),
                usernames.get(s.getUserId()), s.getTitle(), s.getMessageCount(), s.getLastTime(),
                s.getCreateTime())).toList();
    }
}
