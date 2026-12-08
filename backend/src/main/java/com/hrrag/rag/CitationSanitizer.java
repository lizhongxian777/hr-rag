package com.hrrag.rag;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 引用编号校验器：清理大模型编造的"不存在的引用"。
 *
 * <p><b>为什么需要它：</b>本系统把检出片段的序号（[1]…[n]）交给模型，要求它在结论后
 * 标注引用。实测发现模型偶尔会输出超出范围的编号（例如只给了 6 条资料却写 [9]），
 * 前端点击该编号无法跳转到任何原文，"可溯源"的可信度就被破坏了。
 * 这类问题属于生成侧幻觉，无法靠调整 prompt 完全消除，必须在后处理阶段兜底。</p>
 *
 * <p><b>处理策略：</b>保留合法编号，删除越界编号，其余文字一字不改。
 * 同一组里的多个编号（如 {@code [1,9]}）逐个校验，只保留合法的；若一组全部越界则整组删除。
 * 同时统计被删除的数量，供管理端做"引用幻觉率"观测（论文实验章节可引用该指标）。</p>
 */
public final class CitationSanitizer {

    /** 匹配 [1]、[1,2]、[1，2] 这类引用组（兼容中文逗号） */
    private static final Pattern CITATION_GROUP =
            Pattern.compile("\\[(\\d{1,3}(?:\\s*[,，]\\s*\\d{1,3})*)]");

    private CitationSanitizer() {
    }

    /**
     * 清洗结果。
     *
     * @param text    清洗后的正文
     * @param removed 被删除的越界编号个数
     */
    public record Result(String text, int removed) {
    }

    /**
     * @param text       模型原始输出
     * @param validCount 本次真正送给模型的资料条数（合法编号区间为 1..validCount）
     */
    public static Result sanitize(String text, int validCount) {
        if (text == null || text.isEmpty()) {
            return new Result(text, 0);
        }
        Matcher matcher = CITATION_GROUP.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        int removed = 0;
        int last = 0;
        while (matcher.find()) {
            out.append(text, last, matcher.start());
            List<String> kept = new ArrayList<>();
            for (String piece : matcher.group(1).split("\\s*[,，]\\s*")) {
                int n;
                try {
                    n = Integer.parseInt(piece);
                } catch (NumberFormatException e) {
                    continue;
                }
                if (n >= 1 && n <= validCount) {
                    kept.add(String.valueOf(n));
                } else {
                    removed++;
                }
            }
            if (!kept.isEmpty()) {
                out.append('[').append(String.join(",", kept)).append(']');
            }
            last = matcher.end();
        }
        out.append(text.substring(last));
        if (removed == 0) {
            return new Result(stripMarkdownMarks(text), 0);
        }
        // 删除编号后可能留下多余空格或"标点前空格"，顺手收一下，避免排版难看
        String cleaned = out.toString()
                .replaceAll("[ \\t]+([,，。；;、！？!?])", "$1")
                .replaceAll("[ \\t]{2,} ", " ");
        return new Result(stripMarkdownMarks(cleaned), removed);
    }

    /**
     * 去掉模型输出里的 Markdown 标记。前端问答页只做纯文本 + 引用编号高亮渲染，
     * 不解析 Markdown，{@code **加粗**} 与 {@code ## 标题} 的星号井号会原样漏在界面上，
     * 观感很差。这里在入库前统一清理：成对的 {@code **x**} 去壳保留文字、
     * 残余孤立 {@code **} 直接删除、行首标题井号去掉。
     */
    public static String stripMarkdownMarks(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = text.replaceAll("\\*\\*([^*\\n]+?)\\*\\*", "$1");
        out = out.replace("**", "");
        out = out.replaceAll("(?m)^#{1,6}\\s*", "");
        return out;
    }
}
