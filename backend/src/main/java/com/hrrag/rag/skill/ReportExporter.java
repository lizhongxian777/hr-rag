package com.hrrag.rag.skill;

import java.util.List;

/**
 * 结构化报告导出（V2.7 / C-03）：Markdown 与可打印 HTML。
 *
 * <p>导出使用<b>落库快照</b>渲染，不重新调用大模型，因此同一份报告反复导出结果完全一致。
 * HTML 内联了打印样式，浏览器「打印 → 另存为 PDF」即可得到可提交的 PDF 材料。</p>
 */
public final class ReportExporter {

    private ReportExporter() {
    }

    /**
     * 兼容入口：不传记录时间（单测与离线渲染用）。
     */
    public static String markdown(SkillReport r) {
        return markdown(r, null);
    }

    /**
     * 导出 Markdown 快照。
     *
     * @param generatedAt 报告落库时间（由调用方从 skill_run.create_time 传入）。
     *                    不使用导出时刻，保证同一份快照反复导出字节完全一致。
     */
    public static String markdown(SkillReport r, String generatedAt) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(r.title()).append("\n\n");
        sb.append("> 技能：").append(r.skillName()).append("　｜　生成模型：").append(nullSafe(r.model()))
                .append("　｜　耗时：").append(r.latencyMs()).append(" ms")
                .append("　｜　生成时间：").append(time(generatedAt)).append("\n\n");
        if (r.estimate()) {
            sb.append("> **注意：本报告含经验估算内容，不是国家标准要求。**\n\n");
        }
        sb.append(r.summary()).append("\n\n");
        int no = 0;
        for (SkillReport.Section s : r.sections()) {
            no++;
            sb.append("## ").append(no).append(". ").append(s.heading()).append("\n\n");
            switch (s.type()) {
                case "table" -> appendTable(sb, s);
                case "checklist" -> {
                    for (String item : s.items()) {
                        sb.append("- [ ] ").append(item).append("\n");
                    }
                    sb.append("\n");
                }
                case "steps" -> {
                    int i = 0;
                    for (String item : s.items()) {
                        sb.append(++i).append(". ").append(item).append("\n");
                    }
                    sb.append("\n");
                }
                default -> {
                    for (String item : s.items()) {
                        sb.append(item).append("\n\n");
                    }
                }
            }
            if (s.citeIds() != null && !s.citeIds().isEmpty()) {
                sb.append("依据：").append(joinCites(s.citeIds())).append("\n\n");
            }
        }
        sb.append("## 溯源原文\n\n");
        if (r.sources().isEmpty()) {
            sb.append("（本次无检索依据）\n\n");
        }
        for (SkillReport.SourceRef src : r.sources()) {
            sb.append("**[").append(src.rankNo()).append("] 《").append(nullSafe(src.docTitle())).append("》**")
                    .append(src.docNo() == null || src.docNo().isBlank() ? "" : "（" + src.docNo() + "）")
                    .append("　相关度 ").append(String.format("%.3f", src.score())).append("\n\n");
            sb.append("> ").append(nullSafe(src.snippet()).replace("\n", " ")).append("\n\n");
        }
        sb.append("## 免责声明\n\n");
        for (String d : r.disclaimers()) {
            sb.append("- ").append(d).append("\n");
        }
        sb.append("\n---\n家装全流程 AI 知识库智能问答系统 · 结构化技能报告\n");
        return sb.toString();
    }

    public static String html(SkillReport r) {
        return html(r, null);
    }

    public static String html(SkillReport r, String generatedAt) {
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"UTF-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                .append("<title>").append(esc(r.title())).append("</title><style>")
                .append("body{font-family:'Microsoft YaHei',-apple-system,Segoe UI,sans-serif;color:#1f2937;")
                .append("max-width:900px;margin:0 auto;padding:32px 28px;line-height:1.75;background:#fff}")
                .append("h1{font-size:24px;border-bottom:2px solid #2563eb;padding-bottom:12px;margin-bottom:8px}")
                .append("h2{font-size:18px;margin-top:30px;color:#1d4ed8;border-left:4px solid #2563eb;padding-left:10px}")
                .append(".meta{color:#6b7280;font-size:13px;margin-bottom:18px}")
                .append(".summary{background:#f8fafc;border:1px solid #e2e8f0;border-radius:8px;padding:14px 18px;margin:16px 0}")
                .append(".warn{background:#fff7ed;border:1px solid #fed7aa;color:#9a3412;padding:10px 14px;border-radius:6px;margin:12px 0}")
                .append("table{width:100%;border-collapse:collapse;margin:12px 0;font-size:14px}")
                .append("th,td{border:1px solid #dbe2ea;padding:8px 10px;text-align:left;vertical-align:top}")
                .append("th{background:#eff6ff;font-weight:600}tr:nth-child(even) td{background:#fafbfc}")
                .append("ul,ol{padding-left:24px}li{margin:5px 0}")
                .append(".cites{color:#6b7280;font-size:13px;margin-top:6px}")
                .append(".src{border-left:3px solid #cbd5e1;padding:6px 0 6px 14px;margin:14px 0;font-size:13px;color:#374151}")
                .append(".src b{color:#111827}.score{color:#2563eb;font-weight:600}")
                .append(".disc{font-size:13px;color:#4b5563;background:#f9fafb;padding:12px 16px;border-radius:6px}")
                .append("footer{margin-top:36px;border-top:1px solid #e5e7eb;padding-top:12px;color:#9ca3af;font-size:12px}")
                .append("@media print{body{padding:0}h2{page-break-after:avoid}table{page-break-inside:avoid}}")
                .append("</style></head><body>");
        sb.append("<h1>").append(esc(r.title())).append("</h1>");
        sb.append("<div class=\"meta\">技能：").append(esc(r.skillName()))
                .append(" ｜ 生成模型：").append(esc(nullSafe(r.model())))
                .append(" ｜ 耗时：").append(r.latencyMs()).append(" ms")
                .append(" ｜ 生成时间：").append(esc(time(generatedAt))).append("</div>");
        if (r.estimate()) {
            sb.append("<div class=\"warn\">本报告含经验估算内容（金额、占比、工期），不是国家标准要求，请结合实际报价核对。</div>");
        }
        sb.append("<div class=\"summary\">").append(esc(r.summary())).append("</div>");
        int no = 0;
        for (SkillReport.Section s : r.sections()) {
            no++;
            sb.append("<h2>").append(no).append(". ").append(esc(s.heading())).append("</h2>");
            switch (s.type()) {
                case "table" -> {
                    sb.append("<table><thead><tr>");
                    for (String c : s.columns()) {
                        sb.append("<th>").append(esc(c)).append("</th>");
                    }
                    sb.append("</tr></thead><tbody>");
                    for (List<String> row : s.rows()) {
                        sb.append("<tr>");
                        for (String cell : row) {
                            sb.append("<td>").append(esc(cell)).append("</td>");
                        }
                        sb.append("</tr>");
                    }
                    sb.append("</tbody></table>");
                }
                case "checklist" -> {
                    sb.append("<ul>");
                    for (String item : s.items()) {
                        sb.append("<li>☐ ").append(esc(item)).append("</li>");
                    }
                    sb.append("</ul>");
                }
                case "steps" -> {
                    sb.append("<ol>");
                    for (String item : s.items()) {
                        sb.append("<li>").append(esc(item)).append("</li>");
                    }
                    sb.append("</ol>");
                }
                default -> {
                    for (String item : s.items()) {
                        sb.append("<p>").append(esc(item)).append("</p>");
                    }
                }
            }
            if (s.citeIds() != null && !s.citeIds().isEmpty()) {
                sb.append("<div class=\"cites\">依据：").append(esc(joinCites(s.citeIds()))).append("</div>");
            }
        }
        sb.append("<h2>溯源原文</h2>");
        for (SkillReport.SourceRef src : r.sources()) {
            sb.append("<div class=\"src\"><b>[").append(src.rankNo()).append("] 《")
                    .append(esc(nullSafe(src.docTitle()))).append("》</b>")
                    .append(src.docNo() == null || src.docNo().isBlank() ? "" : "（" + esc(src.docNo()) + "）")
                    .append(" <span class=\"score\">相关度 ").append(String.format("%.3f", src.score()))
                    .append("</span><br>").append(esc(nullSafe(src.snippet()))).append("</div>");
        }
        sb.append("<h2>免责声明</h2><div class=\"disc\"><ul>");
        for (String d : r.disclaimers()) {
            sb.append("<li>").append(esc(d)).append("</li>");
        }
        sb.append("</ul></div><footer>家装全流程 AI 知识库智能问答系统 · 结构化技能报告</footer>");
        sb.append("</body></html>");
        return sb.toString();
    }

    private static void appendTable(StringBuilder sb, SkillReport.Section s) {
        List<String> cols = s.columns();
        if (!cols.isEmpty()) {
            sb.append("| ").append(String.join(" | ", cols)).append(" |\n");
            sb.append("|").append("--- |".repeat(cols.size())).append("\n");
        }
        for (List<String> row : s.rows()) {
            sb.append("| ");
            for (int i = 0; i < Math.max(1, cols.size()); i++) {
                sb.append(i < row.size() ? row.get(i).replace("|", "\\|").replace("\n", " ") : "").append(" | ");
            }
            sb.append("\n");
        }
        sb.append("\n");
    }

    private static String joinCites(List<Integer> ids) {
        StringBuilder sb = new StringBuilder();
        for (Integer id : ids) {
            sb.append("[").append(id).append("] ");
        }
        return sb.toString().trim();
    }

    private static String time(String generatedAt) {
        return generatedAt == null || generatedAt.isBlank() ? "—" : generatedAt;
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
