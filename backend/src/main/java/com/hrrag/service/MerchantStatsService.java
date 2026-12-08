package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.dto.Requests;
import com.hrrag.entity.MerchantInsightLog;
import com.hrrag.mapper.DemandSignalMapper;
import com.hrrag.mapper.MerchantInsightLogMapper;
import com.hrrag.mapper.MerchantStatsMapper;
import com.hrrag.security.SecurityUtils;
import com.hrrag.vo.Views;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 商家需求趋势看板与 AI 趋势解读（V2.8）。
 *
 * <p><b>小样本保护：</b>窗口内脱敏提问数不足 {@link #MIN_SAMPLE} 时 {@code enough=false}，
 * 只出计数不出结论，且 AI 解读接口直接拒绝 —— 用 3 条数据编"业主需求上涨"是误导。</p>
 *
 * <p><b>数据边界：</b>看板读的是 {@code demand_signal} 日聚合与 {@code product_click} 计数，
 * 不含提问原文与业主身份；AI 只拿到聚合指标，拿不到会话内容，因此不可能反推个人隐私。</p>
 */
@Slf4j
@Service
public class MerchantStatsService {

    /** 少于 5 条脱敏提问不输出聚合结论 */
    private static final int MIN_SAMPLE = 5;

    private final DemandSignalMapper signalMapper;
    private final MerchantStatsMapper statsMapper;
    private final MerchantInsightLogMapper insightLogMapper;
    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;
    private final String modelName;

    public MerchantStatsService(DemandSignalMapper signalMapper, MerchantStatsMapper statsMapper,
                                MerchantInsightLogMapper insightLogMapper, ChatModel chatModel,
                                ObjectMapper objectMapper,
                                @Value("${spring.ai.openai.chat.options.model:deepseek-chat}") String modelName) {
        this.signalMapper = signalMapper;
        this.statsMapper = statsMapper;
        this.insightLogMapper = insightLogMapper;
        this.objectMapper = objectMapper;
        this.modelName = modelName;
        this.chatClient = ChatClient.builder(chatModel).build();
    }

    public Views.DashboardView dashboard(int days) {
        int window = days == 30 ? 30 : 7;
        Long merchantId = SecurityUtils.currentMerchantId();
        LocalDate from = LocalDate.now().minusDays(window - 1L);
        long sample = signalMapper.sampleSize(from);
        boolean enough = sample >= MIN_SAMPLE;
        List<Views.Metric> topQuestions = metrics("QUESTION", from, 10);
        List<Views.Metric> topScenes = metrics("SCENE", from, 10);
        List<Views.Metric> topCategories = metrics("CATEGORY", from, 10);
        List<Views.Metric> topBudgets = metrics("BUDGET", from, 6);
        List<Views.Metric> topLayouts = metrics("LAYOUT", from, 6);
        List<Views.Metric> clicks = clicks(merchantId, from.atStartOfDay(), 10);
        List<Views.TrendPoint> trend = trend(from);
        String notice = enough
                ? "数据来自业主提问的脱敏日聚合，仅反映本平台提问与点击行为，不代表市场调研结论。"
                : "当前窗口样本量不足（" + sample + " 条，需 ≥" + MIN_SAMPLE + " 条），暂不展示聚合结论与 AI 解读。";
        return new Views.DashboardView(window, sample, enough, topQuestions, topScenes,
                topCategories, topBudgets, topLayouts, clicks, trend, notice);
    }

    /** 商家向 AI 提问：只把聚合指标注入上下文，不检索、不读会话原文 */
    public Views.InsightView insight(Requests.InsightReq req) {
        Long merchantId = SecurityUtils.currentMerchantId();
        Views.DashboardView board = dashboard(req.days() == null ? 7 : req.days());
        if (!board.enough()) {
            throw new BizException(ResultCode.BAD_REQUEST,
                    "样本量不足（" + board.sampleSize() + " 条），暂不能生成趋势解读，请积累更多提问后再试");
        }
        String metricsJson;
        try {
            metricsJson = objectMapper.writeValueAsString(Map.of(
                    "窗口天数", board.days(),
                    "样本量", board.sampleSize(),
                    "高频问题", board.topQuestions(),
                    "热门场景", board.topScenes(),
                    "意向品类", board.topCategories(),
                    "预算档", board.topBudgets(),
                    "户型分布", board.topLayouts(),
                    "本店商品点击", board.productClicks(),
                    "按日趋势", board.trend()));
        } catch (Exception e) {
            throw new BizException(ResultCode.ERROR, "指标序列化失败");
        }
        long start = System.currentTimeMillis();
        String answer;
        try {
            answer = chatClient.prompt()
                    .system("""
                            你是家装平台商家端的数据分析助手。你只会收到一份「脱敏聚合指标」JSON。
                            硬性规则：
                            1. 只能依据给定指标回答，不得编造具体百分比、增长率、市场规模、竞品数据或用户原话；
                            2. 指标里没有的维度就明确说「暂无数据」，不要推测；
                            3. 输出 3~5 条中文要点，每条不超过 60 字，聚焦：哪些场景/品类提问多、预算与户型特征、
                               本店商品点击表现、可以给商家的选品或内容建议；
                            4. 结尾必须原样保留这句：以上为平台内脱敏行为数据的解读，非市场调研结论，不构成经营决策依据。
                            5. 不要输出 Markdown 标题、不要输出 JSON、不要复述整份指标。
                            """)
                    .user("商家提问：" + req.question().trim()
                            + "\n\n脱敏聚合指标（唯一事实来源）：\n" + metricsJson)
                    .options(OpenAiChatOptions.builder().maxTokens(700).temperature(0.3).build())
                    .call().content();
        } catch (Exception e) {
            log.warn("AI 趋势解读调用失败：{}", e.getMessage());
            throw new BizException(ResultCode.MODEL_SERVICE_ERROR, "大模型服务暂时不可用，请稍后重试");
        }
        long latency = System.currentTimeMillis() - start;
        String model = modelName;
        LocalDateTime now = LocalDateTime.now();
        MerchantInsightLog log = new MerchantInsightLog();
        log.setMerchantId(merchantId);
        log.setUserId(SecurityUtils.currentUserId());
        log.setQuestion(req.question().trim());
        log.setAnswer(answer);
        log.setMetricsJson(metricsJson.length() > 60000 ? metricsJson.substring(0, 60000) : metricsJson);
        log.setModel(model);
        log.setLatencyMs(latency);
        log.setCreateTime(now);
        insightLogMapper.insert(log);
        return new Views.InsightView(req.question().trim(), answer, model, latency, metricsJson, now);
    }

    public List<Views.InsightBrief> insights() {
        Long merchantId = SecurityUtils.currentMerchantId();
        return insightLogMapper.selectList(Wrappers.<MerchantInsightLog>lambdaQuery()
                        .eq(MerchantInsightLog::getMerchantId, merchantId)
                        .orderByDesc(MerchantInsightLog::getId).last("LIMIT 30"))
                .stream()
                .map(l -> new Views.InsightBrief(l.getId(), l.getQuestion(), l.getModel(),
                        l.getLatencyMs(), l.getCreateTime()))
                .toList();
    }

    /* ------------------------------ 私有 ------------------------------ */

    private List<Views.Metric> metrics(String dimension, LocalDate from, int limit) {
        List<Map<String, Object>> rows = signalMapper.top(dimension, from, limit);
        List<Views.Metric> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object label = row.get("label");
            Object value = row.get("value");
            if (label == null || value == null) {
                continue;
            }
            out.add(new Views.Metric(String.valueOf(label), ((Number) value).longValue(), null));
        }
        return out;
    }

    private List<Views.Metric> clicks(Long merchantId, LocalDateTime from, int limit) {
        List<Views.Metric> out = new ArrayList<>();
        for (Map<String, Object> row : statsMapper.productClicks(merchantId, from, limit)) {
            Object label = row.get("label");
            Object value = row.get("value");
            if (label == null || value == null) {
                continue;
            }
            Object extra = row.get("extra");
            out.add(new Views.Metric(String.valueOf(label), ((Number) value).longValue(),
                    extra == null ? null : "最近点击 " + extra));
        }
        return out;
    }

    private List<Views.TrendPoint> trend(LocalDate from) {
        List<Views.TrendPoint> out = new ArrayList<>();
        for (Map<String, Object> row : signalMapper.trend(from)) {
            out.add(new Views.TrendPoint(String.valueOf(row.get("day")),
                    number(row.get("questions")), number(row.get("clicks"))));
        }
        return out;
    }

    private static long number(Object o) {
        return o instanceof Number n ? n.longValue() : 0L;
    }
}
