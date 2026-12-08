package com.hrrag.service.document;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 文本清洗器。
 *
 * <p>针对家装国标 PDF 的典型噪声做规则化清洗，顺序为：
 * 1) 统一全角/半角与空白；2) 去除页码行、纯符号行；
 * 3) 去除页眉页脚（在文档中高频重复的短行）；
 * 4) 合并被 PDF 强制换行打断的句子；5) 压缩多余空行。</p>
 *
 * <p>清洗质量直接决定切片可读性与检索命中率，是 RAG 工程中容易被忽略但很关键的一步。</p>
 */
@Component
public class TextCleaner {

    /** 纯页码行：如 "3"、"- 12 -"、"第 5 页"、"5/20" */
    private static final Pattern PAGE_NO = Pattern.compile("^[-—\\s]*(第\\s*)?\\d{1,4}\\s*(页)?[-—\\s]*(/\\s*\\d{1,4})?$");

    /** 只有符号、没有语义的行 */
    private static final Pattern SYMBOL_ONLY = Pattern.compile("^[\\s\\p{Punct}·、，。；：？！“”‘’（）《》【】—…]+$");

    /** 中文句子结束符 */
    private static final Pattern SENTENCE_END = Pattern.compile("[。！？；：]$");

    /**
     * 执行清洗。
     *
     * @param raw 原始文本
     * @return 清洗后的正文
     */
    public String clean(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "";
        }
        // 1. 字符级归一化
        String text = raw.replace("\r\n", "\n").replace('\r', '\n')
                .replace('\u00A0', ' ')          // 不换行空格
                .replace('\u3000', ' ')          // 全角空格
                .replace("\u0000", "")
                .replaceAll("[\\t\\x0B\\f]+", " ");

        String[] rawLines = text.split("\n");
        // 2. 统计短行出现频次，用于识别页眉/页脚（同一行在 3 页以上重复出现）
        Map<String, Integer> freq = new HashMap<>();
        for (String line : rawLines) {
            String key = line.trim();
            if (key.length() > 0 && key.length() <= 40) {
                freq.merge(key, 1, Integer::sum);
            }
        }

        List<String> kept = new ArrayList<>();
        for (String line : rawLines) {
            String t = line.trim().replaceAll(" {2,}", " ");
            if (t.isEmpty()) {
                kept.add("");
                continue;
            }
            if (PAGE_NO.matcher(t).matches() || SYMBOL_ONLY.matcher(t).matches()) {
                continue;
            }
            // 页眉页脚：短行且重复出现次数 >= 3（PDF 每页都带的标题/单位名）
            Integer count = freq.get(t);
            if (t.length() <= 40 && count != null && count >= 3 && !t.endsWith("。")) {
                continue;
            }
            kept.add(t);
        }

        // 3. 合并被 PDF 强制换行打断的中文句子
        StringBuilder merged = new StringBuilder();
        for (int i = 0; i < kept.size(); i++) {
            String line = kept.get(i);
            if (line.isEmpty()) {
                merged.append('\n');
                continue;
            }
            String next = i + 1 < kept.size() ? kept.get(i + 1) : "";
            merged.append(line);
            boolean nextIsContinuation = !next.isEmpty()
                    && !SENTENCE_END.matcher(line).find()
                    && !line.matches("^[0-9一二三四五六七八九十]+[.、．].*")   // 条款编号另起一行
                    && !next.matches("^[0-9一二三四五六七八九十]+[.、．].*")
                    && !next.startsWith("表")
                    && !next.startsWith("图");
            if (!nextIsContinuation) {
                merged.append('\n');
            }
        }

        // 4. 空行压缩 + 首尾清理
        return merged.toString()
                .replaceAll("\n{3,}", "\n\n")
                .trim();
    }

    /**
     * 生成用于展示的纯文本摘要（详情页预览用）。
     */
    public String preview(String text, int maxLength) {
        if (!StringUtils.hasText(text)) {
            return "";
        }
        String flat = text.replaceAll("\\s+", " ").trim();
        return flat.length() <= maxLength ? flat : flat.substring(0, maxLength) + "…";
    }
}
