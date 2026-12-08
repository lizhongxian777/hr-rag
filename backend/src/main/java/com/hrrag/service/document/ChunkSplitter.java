package com.hrrag.service.document;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 文本分块器（语义友好的"段落优先 + 定长兜底"策略）。
 *
 * <p>为什么不用固定窗口硬切：家装国标里"4.1.2 防水层应从地面延伸到墙面，高出地面 300mm"
 * 这类条款一旦被切断，检索出来的片段就会失去主语和数值条件，导致大模型答非所问。
 * 本实现优先按段落聚合，超过阈值时按句子边界回退，并在相邻块之间保留 overlap 个字符，
 * 保证跨块语义连续。</p>
 */
@Component
public class ChunkSplitter {

    /** 句子结束符（中英文） */
    private static final String SENTENCE_DELIMITERS = "。！？；!?;\n";

    /**
     * 分块。
     *
     * @param text      清洗后的正文
     * @param maxSize   单块最大字符数
     * @param overlap   相邻块重叠字符数
     * @return 切片列表（已去除空白块）
     */
    public List<String> split(String text, int maxSize, int overlap) {
        List<String> chunks = new ArrayList<>();
        if (!StringUtils.hasText(text)) {
            return chunks;
        }
        // 1. 先按空行切成段落
        String[] paragraphs = text.split("\n{2,}");
        StringBuilder buffer = new StringBuilder();
        String carry = ""; // 上一切片的尾部，作为下一片的上下文重叠

        for (String paragraph : paragraphs) {
            String p = paragraph.trim();
            if (p.isEmpty()) {
                continue;
            }
            // 单段超长：按句子拆成多个子段
            if (p.length() > maxSize) {
                for (String seg : splitBySentence(p, maxSize)) {
                    if (buffer.length() > 0) {
                        chunks.add(buffer.toString().trim());
                        buffer.setLength(0);
                    }
                    buffer.append(carry).append(seg);
                    carry = tail(buffer.toString(), overlap);
                    chunks.add(buffer.toString().trim());
                    buffer.setLength(0);
                }
                continue;
            }
            if (buffer.length() + p.length() + 1 > maxSize && buffer.length() > 0) {
                chunks.add(buffer.toString().trim());
                String prev = buffer.toString();
                buffer.setLength(0);
                carry = tail(prev, overlap);
                buffer.append(carry);
            }
            if (buffer.length() > 0) {
                buffer.append('\n');
            }
            buffer.append(p);
        }
        if (buffer.length() > 0) {
            String last = buffer.toString().trim();
            if (!last.isEmpty()) {
                chunks.add(last);
            }
        }
        // 2. 过滤过短的碎片（如孤立的"续表"），避免污染检索
        return chunks.stream()
                .map(String::trim)
                .filter(c -> c.length() >= 20)
                .toList();
    }

    /** 把超长段落按句子边界切成不超过 maxSize 的片段 */
    private List<String> splitBySentence(String paragraph, int maxSize) {
        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int start = 0;
        for (int i = 0; i < paragraph.length(); i++) {
            current.append(paragraph.charAt(i));
            boolean isDelimiter = SENTENCE_DELIMITERS.indexOf(paragraph.charAt(i)) >= 0;
            if (isDelimiter || current.length() >= maxSize) {
                result.add(current.toString().trim());
                current.setLength(0);
                start = i + 1;
            }
        }
        if (current.length() > 0 && start < paragraph.length()) {
            result.add(current.toString().trim());
        }
        return result.stream().filter(StringUtils::hasText).toList();
    }

    /** 取尾部 overlap 个字符，并尽量从句子起始处开始，避免半句 */
    private String tail(String text, int overlap) {
        if (text.length() <= overlap) {
            return text;
        }
        String tail = text.substring(text.length() - overlap);
        int idx = -1;
        for (int i = 0; i < tail.length(); i++) {
            if (SENTENCE_DELIMITERS.indexOf(tail.charAt(i)) >= 0) {
                idx = i;
            }
        }
        return idx >= 0 && idx + 1 < tail.length() ? tail.substring(idx + 1) : tail;
    }
}
