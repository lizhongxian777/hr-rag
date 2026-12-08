package com.hrrag.rag.skill;

import java.util.List;

/**
 * 结构化技能报告（V2.7 / 需求 C-03）。
 *
 * <p>与 {@code HouseAdvice.answer}（自由文本）不同，报告是可渲染、可对比、可导出的结构：
 * 分节支持 table / checklist / steps / text 四种类型，每节带引用编号，末尾带免责声明。</p>
 *
 * <p><b>为什么带 rankNo 与 score：</b>报告落库后回看时，溯源仍要显示「相关度 0.xxx」的具体数值，
 * 之前房屋建议曾因传 null 显示成「相关度 -」，这里在生成时就把数值固化进快照。</p>
 */
public record SkillReport(
        String skillCode,
        String skillName,
        String title,
        String summary,
        List<Section> sections,
        List<SourceRef> sources,
        List<String> disclaimers,
        boolean estimate,
        String model,
        long latencyMs) {

    /** 报告分节。type 决定前端渲染方式；citeIds 是 1-based 的溯源序号 */
    public record Section(String type, String heading, List<String> columns,
                          List<List<String>> rows, List<String> items, List<Integer> citeIds) {
    }

    /** 溯源快照（与报告正文的 citeIds 一一对应） */
    public record SourceRef(Integer rankNo, Long chunkId, Long docId, String docTitle,
                            String docNo, String snippet, double score, String url) {
    }
}
