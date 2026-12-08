package com.hrrag.rag.skill;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.config.AppProperties;
import com.hrrag.rag.HybridRetriever;
import com.hrrag.rag.RetrievalHit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 技能执行编排器（V2.7 / S-01~S-06、C-03）。
 *
 * <p>链路：参数 → 组题 → 混合检索（国标依据）→ 规则计算（仅预算技能，不交给 LLM 算数）
 * → ChatClient 按固定 JSON 结构生成 → 容错解析 → 引用编号校验 → 结构化报告。</p>
 *
 * <p><b>防幻觉：</b>{@code needRag=true} 的技能检索不到依据时返回 {@code null}，
 * 由上层给出「暂无依据」提示，绝不生成一份看似专业但无出处的报告。</p>
 */
@Slf4j
@Component
public class SkillOrchestrator {

    private static final List<String> SECTION_TYPES = List.of("table", "checklist", "steps", "text");

    private final HybridRetriever hybridRetriever;
    private final AppProperties properties;
    private final ObjectMapper objectMapper;
    private final ChatClient chatClient;
    private final String systemPrompt;
    private final String modelName;

    public SkillOrchestrator(HybridRetriever hybridRetriever,
                             AppProperties properties,
                             ObjectMapper objectMapper,
                             ChatModel chatModel,
                             @Value("classpath:prompts/skill-system.st") Resource systemPromptResource,
                             @Value("${spring.ai.openai.chat.options.model:qwen-plus}") String modelName)
            throws IOException {
        this.hybridRetriever = hybridRetriever;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.chatClient = ChatClient.builder(chatModel).build();
        this.systemPrompt = systemPromptResource.getContentAsString(StandardCharsets.UTF_8);
        this.modelName = modelName;
    }

    /**
     * 执行一次技能。
     *
     * @return 结构化报告；检索不到依据时返回 {@code null}
     */
    public SkillReport generate(SkillDefinition skill, Map<String, Object> params,
                                String question, String houseProfile) {
        long start = System.currentTimeMillis();
        String query = buildQuery(skill, params, question);
        List<RetrievalHit> hits = hybridRetriever.retrieve(query);
        if (hits.isEmpty()) {
            log.info("技能[{}]未检索到依据，不生成报告: {}", skill.code(), query);
            return null;
        }

        List<List<String>> computed = "BUDGET_PLAN".equals(skill.code()) ? budgetRows(params) : List.of();
        String prompt = buildPrompt(skill, params, question, houseProfile, hits, computed);
        String raw;
        try {
            // 结构化报告比普通问答长得多：全局 max-tokens 只有 1800，
            // 长表格 JSON 会被截断。这里单独放宽上限，并配合 JSONL 逐行容错。
            raw = chatClient.prompt()
                    .system(systemPrompt)
                    .user(prompt)
                    .options(OpenAiChatOptions.builder().maxTokens(4096).temperature(0.2).build())
                    .call()
                    .content();
        } catch (Exception e) {
            log.error("技能[{}]生成失败", skill.code(), e);
            throw new BizException(ResultCode.MODEL_SERVICE_ERROR, "大模型服务暂时不可用：" + e.getMessage());
        }
        if (!StringUtils.hasText(raw)) {
            throw new BizException(ResultCode.MODEL_SERVICE_ERROR, "大模型返回内容为空");
        }

        long cost = System.currentTimeMillis() - start;
        SkillReport report = parseReport(raw, skill, params, hits, cost, computed);
        log.info("技能[{}]生成完成：{} 个分节，{} 条依据，{}ms", skill.code(),
                report.sections().size(), hits.size(), cost);
        return report;
    }

    /* ------------------------------ 检索组题 ------------------------------ */

    /** 组题以规范术语为主，用户原话只作补充，避免口语化问题拖累召回 */
    private String buildQuery(SkillDefinition skill, Map<String, Object> params, String question) {
        StringBuilder sb = new StringBuilder();
        sb.append(switch (skill.code()) {
            case "BUDGET_PLAN" -> "住宅室内装饰装修 工程计价 分项构成 材料与人工 预算 规范要求";
            case "STYLE_PLAN" -> "住宅室内装饰装修 设计 空间布局 采光 层高 材料选用 规范要求";
            case "MATERIAL_GUIDE" -> "住宅装饰装修 材料 性能指标 有害物质限量 进场验收 规范要求";
            case "CONSTRUCTION_PLAN" -> "住宅室内装饰装修 施工工序 隐蔽工程验收 防水工程 施工规范";
            case "ACCEPTANCE_CHECK" -> "住宅室内装饰装修 工程质量验收 允许偏差 检验方法 规范";
            case "AFTERSALE_GUARD" -> "住宅室内装饰装修 工程质量保修 防水 渗漏 裂缝 责任 规范";
            default -> skill.name();
        });
        sb.append(" ").append(str(params, "scene")).append(" ").append(str(params, "scope"))
                .append(" ").append(str(params, "stage")).append(" ").append(str(params, "category"))
                .append(" ").append(str(params, "style"));
        if (StringUtils.hasText(question)) {
            sb.append(" ").append(question.length() > 120 ? question.substring(0, 120) : question);
        }
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    /* ------------------------------ 经验估算（不调 LLM） ------------------------------ */

    /**
     * 八类预算分配。占比是经验基准，金额由 Java 计算，LLM 只做解读与风险提示，
     * 避免大模型算错数（沿用 docs/08 E-09 的约定）。
     */
    private List<List<String>> budgetRows(Map<String, Object> params) {
        double budget = num(params.get("budget"));
        double area = num(params.get("area"));
        boolean includeAppliance = !"不包含".equals(str(params, "includeAppliance"));
        String[] names = {"基础施工（拆改/水电/防水）", "主材（瓷砖/地板/板材）", "厨卫设备", "门窗",
                "家具与软装", "家电", "设计与管理费", "预备金"};
        double[] ratios = includeAppliance
                ? new double[]{0.18, 0.25, 0.13, 0.08, 0.13, 0.12, 0.06, 0.05}
                : new double[]{0.22, 0.30, 0.15, 0.09, 0.15, 0.00, 0.05, 0.04};
        String[] notes = {
                "隐蔽工程不建议压缩", "占比最高，色差与批次需一次备齐", "含橱柜、洁具、五金",
                "关注气密性与隔声", "可分期添置", includeAppliance ? "含空调/厨电/洗烘" : "本次预算不含家电",
                "含设计出图与现场管理", "建议不低于总预算 5%，用于变更与返工"
        };
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            double amount = budget * ratios[i];
            String range = ratios[i] == 0 ? "—"
                    : String.format("%.2f ~ %.2f", amount * 0.9, amount * 1.1);
            rows.add(List.of(names[i], String.format("%.0f%%", ratios[i] * 100), range, notes[i]));
        }
        if (area > 0 && area < 60) {
            rows.add(List.of("小户型提示", "—", "—", "面积小于 60㎡ 时硬装单位造价偏高，主材与预备金占比建议上调"));
        }
        return rows;
    }

    /* ------------------------------ 提示词 ------------------------------ */

    private String buildPrompt(SkillDefinition skill, Map<String, Object> params, String question,
                               String houseProfile, List<RetrievalHit> hits, List<List<String>> computed) {
        int maxChars = properties.rag().maxContextChars();
        List<String> blocks = new ArrayList<>();
        int used = 0;
        int index = 0;
        for (RetrievalHit hit : hits) {
            String block = "[" + (index + 1) + "] 《" + safe(hit.docTitle()) + "》"
                    + (StringUtils.hasText(hit.docNo()) ? "（" + hit.docNo() + "）" : "")
                    + "\n" + (hit.content() == null ? "" : hit.content().trim()) + "\n\n";
            if (used + block.length() > maxChars) {
                break;
            }
            blocks.add(block);
            used += block.length();
            index++;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("【技能】").append(skill.name()).append("\n");
        sb.append("【技能参数】\n");
        for (SkillDefinition.SkillParam p : skill.params()) {
            Object v = params.get(p.key());
            if (v != null && StringUtils.hasText(v.toString())) {
                sb.append("- ").append(p.label()).append("：").append(v)
                        .append(StringUtils.hasText(p.unit()) ? " " + p.unit() : "").append("\n");
            }
        }
        if (StringUtils.hasText(houseProfile)) {
            sb.append("\n【用户房屋档案】\n").append(houseProfile).append("\n");
        }
        if (StringUtils.hasText(question)) {
            sb.append("\n【用户补充问题】\n").append(question).append("\n");
        }
        if (!computed.isEmpty()) {
            sb.append("\n【计算结果】（程序计算，金额与占比原样引用，禁止改动）\n");
            sb.append("| 分项 | 建议占比 | 金额区间（万元） | 说明 |\n");
            for (List<String> row : computed) {
                sb.append("| ").append(String.join(" | ", row)).append(" |\n");
            }
            sb.append("总预算：").append(str(params, "budget")).append(" 万元；以上为经验估算，非国家标准。\n");
        }
        sb.append("\n【参考资料】（共 ").append(index).append(" 条，编号 1~").append(index)
                .append("，citeIds 只能使用该范围内的编号）\n");
        blocks.forEach(sb::append);
        sb.append("\n【报告结构要求】\n").append(skill.reportInstruction()).append("\n");
        sb.append("请按系统提示的 JSONL 格式输出：每行一个完整 JSON 对象，不要输出其他文字。");
        return sb.toString();
    }

    /* ------------------------------ 容错解析 ------------------------------ */

    /**
     * 兼容整块 JSON 与 JSONL 两种输出。
     *
     * <p><b>为什么改用 JSONL：</b>模型输出一旦被 token 上限截断，整块 JSON 会整体解析失败、
     * 报告只能降级成纯文本；逐行 JSON 只会丢掉被截断的最后一行，前面已完整的分节照常可用。
     * 每行独立解析，坏行直接跳过，任何单行出错都不影响整份报告。</p>
     */
    private SkillReport parseReport(String raw, SkillDefinition skill, Map<String, Object> params,
                                    List<RetrievalHit> hits, long cost, List<List<String>> computed) {
        List<SkillReport.Section> sections = new ArrayList<>();
        String title = skill.name() + "报告";
        String summary = "";
        List<String> extraDisclaimers = new ArrayList<>();
        try {
            JsonNode root = tryParse(extractJson(raw));
            if (root != null && root.has("sections")) {
                title = text(root, "title", title);
                summary = text(root, "summary", "");
                for (JsonNode n : root.path("sections")) {
                    sections.add(toSection(n, hits.size()));
                }
                extraDisclaimers.addAll(strings(root.path("disclaimers")));
            } else {
                for (String line : raw.split("\\R")) {
                    String lineText = line.trim();
                    if (!lineText.startsWith("{")) {
                        continue;   // 解释文字、代码块围栏、被截断的残行
                    }
                    JsonNode n = tryParse(lineText);
                    if (n == null) {
                        continue;
                    }
                    String kind = text(n, "kind", "section");
                    if ("meta".equals(kind)) {
                        title = text(n, "title", title);
                        summary = text(n, "summary", summary);
                    } else if ("disclaimer".equals(kind)) {
                        String d = text(n, "text", "");
                        if (StringUtils.hasText(d)) {
                            extraDisclaimers.add(d);
                        }
                    } else if (n.has("sections")) {
                        // 整块 JSON 恰好写在同一行时也能识别
                        title = text(n, "title", title);
                        summary = text(n, "summary", summary);
                        for (JsonNode s : n.path("sections")) {
                            sections.add(toSection(s, hits.size()));
                        }
                        extraDisclaimers.addAll(strings(n.path("disclaimers")));
                    } else {
                        sections.add(toSection(n, hits.size()));
                    }
                }
            }
        } catch (Exception e) {
            log.warn("技能[{}]结构化解析异常：{}", skill.code(), e.getMessage());
        }
        if (sections.isEmpty()) {
            log.warn("技能[{}]未解析出任何分节，降级为原文展示", skill.code());
            sections.add(new SkillReport.Section("text", "生成内容（模型未按约定结构输出）",
                    List.of(), List.of(), List.of(raw.trim()), List.of()));
            summary = "本次未能生成结构化分节，已按原文展示，可重新执行。";
        }
        // 预算技能：计算结果必须在报告里原样出现，不能只靠模型转述
        if (!computed.isEmpty()) {
            sections.add(0, new SkillReport.Section("table", "预算分配（经验估算，非国家标准）",
                    List.of("分项", "建议占比", "金额区间（万元）", "说明"), computed, List.of(), List.of()));
        }

        List<SkillReport.SourceRef> sources = new ArrayList<>();
        for (int i = 0; i < hits.size(); i++) {
            RetrievalHit h = hits.get(i);
            String snippet = h.content() == null ? "" : h.content().trim();
            if (snippet.length() > 400) {
                snippet = snippet.substring(0, 400) + "…";
            }
            sources.add(new SkillReport.SourceRef(i + 1, h.chunkId(), h.docId(), h.docTitle(),
                    h.docNo(), snippet, Math.round(h.score() * 1_000_000) / 1_000_000.0, h.url()));
        }

        List<String> disclaimers = new ArrayList<>();
        disclaimers.add("本报告由 AI 依据已入库的家装规范片段生成，仅供装修决策参考，施工前请由具备资质的单位复核。");
        if (skill.estimate()) {
            disclaimers.add("报告中的金额、占比与工期属于经验估算，不是国家标准要求，请结合实际报价核对。");
        }
        disclaimers.add("引用编号对应下方「溯源原文」，相关度为检索重排得分，数值越高表示与问题越相关。");
        for (String d : extraDisclaimers) {
            if (StringUtils.hasText(d) && !disclaimers.contains(d) && disclaimers.size() < 8) {
                disclaimers.add(d);
            }
        }
        if (!StringUtils.hasText(summary)) {
            summary = "已按「" + skill.name() + "」整理结构化建议，共 " + sections.size()
                    + " 个分节、" + sources.size() + " 条规范依据。";
        }
        if (!title.contains(str(params, "budget")) && StringUtils.hasText(str(params, "budget"))
                && "BUDGET_PLAN".equals(skill.code())) {
            title = title + "（" + str(params, "budget") + " 万元）";
        }
        return new SkillReport(skill.code(), skill.name(), title, summary, sections, sources,
                disclaimers, skill.estimate(), modelName, cost);
    }

    /** 单行 / 整块 JSON 容错解析：坏数据返回 null，不让一行拖垮整份报告 */
    private JsonNode tryParse(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            JsonNode n = objectMapper.readTree(json);
            return n != null && n.isObject() ? n : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static SkillReport.Section toSection(JsonNode node, int maxCite) {
        String type = text(node, "type", "text");
        if (!SECTION_TYPES.contains(type)) {
            type = "text";
        }
        return new SkillReport.Section(type, text(node, "heading", "分节"),
                strings(node.path("columns")), rows(node.path("rows")),
                strings(node.path("items")), citeIds(node.path("citeIds"), maxCite));
    }

    private static String extractJson(String raw) {
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        return (start >= 0 && end > start) ? raw.substring(start, end + 1) : raw;
    }

    private static String text(JsonNode node, String field, String fallback) {
        JsonNode v = node == null ? null : node.get(field);
        return v == null || v.isNull() || !StringUtils.hasText(v.asText()) ? fallback : v.asText();
    }

    private static List<String> strings(JsonNode node) {
        List<String> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode n : node) {
                if (!n.isNull() && StringUtils.hasText(n.asText()) && out.size() < 60) {
                    out.add(n.asText());
                }
            }
        }
        return out;
    }

    private static List<List<String>> rows(JsonNode node) {
        List<List<String>> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode n : node) {
                if (out.size() >= 40) {
                    break;
                }
                if (n.isArray()) {
                    out.add(strings(n));
                } else if (!n.isNull() && StringUtils.hasText(n.asText())) {
                    out.add(List.of(n.asText()));
                }
            }
        }
        return out;
    }

    private static List<Integer> citeIds(JsonNode node, int max) {
        List<Integer> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode n : node) {
                try {
                    int v = Integer.parseInt(n.asText().trim());
                    if (v >= 1 && v <= max && !out.contains(v)) {
                        out.add(v);
                    }
                } catch (Exception ignored) {
                    // 模型给出非数字编号，直接丢弃
                }
            }
        }
        return out;
    }

    /* ------------------------------ 小工具 ------------------------------ */

    private static String str(Map<String, Object> params, String key) {
        Object v = params.get(key);
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static double num(Object v) {
        if (v == null) {
            return 0;
        }
        try {
            return Double.parseDouble(String.valueOf(v).trim().replaceAll("[^0-9.]", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    private static String safe(String value) {
        return StringUtils.hasText(value) ? value : "未命名文档";
    }

    /** 供 SkillService 组装房屋档案时使用（避免重复序列化逻辑） */
    public static Map<String, Object> emptyParams() {
        return new LinkedHashMap<>();
    }
}
