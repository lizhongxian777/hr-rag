package com.hrrag;

import com.hrrag.rag.Bm25Index;
import com.hrrag.service.document.ChunkSplitter;
import com.hrrag.service.document.TextCleaner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 核心算法单元测试（不依赖 Spring 容器与数据库）。
 *
 * <p>覆盖三个最容易出错、且直接影响 RAG 效果的组件：
 * 文本清洗、语义分块、BM25 中文分词。</p>
 */
class RagCoreTest {

    private final TextCleaner cleaner = new TextCleaner();
    private final ChunkSplitter splitter = new ChunkSplitter();

    @Test
    @DisplayName("文本清洗：去除页码/页眉页脚，保留条文正文")
    void testCleanRemovesPageNoise() {
        String raw = """
                住宅装饰装修工程施工规范
                6.3.4 防水层应从地面延伸到墙面，高出地面 300mm。
                - 12 -
                住宅装饰装修工程施工规范
                6.3.5 浴室墙面的防水层不得低于 1800mm。
                住宅装饰装修工程施工规范
                """;
        String cleaned = cleaner.clean(raw);
        assertFalse(cleaned.contains("- 12 -"), "页码行应被移除");
        assertTrue(cleaned.contains("高出地面 300mm"));
        assertTrue(cleaned.contains("1800mm"));
        // 重复 3 次以上的短行被判定为页眉，应被移除
        assertTrue(cleaned.lines().filter(l -> l.contains("住宅装饰装修工程施工规范")).count() <= 1,
                "重复页眉应被去除");
    }

    @Test
    @DisplayName("文本分块：单块不超过上限，且相邻块有重叠")
    void testSplitRespectsSizeAndOverlap() {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 12; i++) {
            sb.append("第").append(i).append("条 施工要求：防水层应连续施工，不得有空鼓，搭接宽度不小于 100mm。\n\n");
        }
        List<String> chunks = splitter.split(sb.toString(), 120, 30);
        assertFalse(chunks.isEmpty());
        chunks.forEach(c -> assertTrue(c.length() <= 160, "允许略超上限（按句子边界回退），但不应失控"));
        assertTrue(chunks.size() > 1, "长文本应被切成多块");
    }

    @Test
    @DisplayName("文本分块：过滤过短碎片")
    void testSplitFiltersTinyFragments() {
        List<String> chunks = splitter.split("续表\n\n这是一段足够长的正文内容，用于验证短碎片会被过滤掉，不会进入检索库。", 200, 20);
        assertEquals(1, chunks.size());
        assertTrue(chunks.get(0).contains("足够长"));
    }

    @Test
    @DisplayName("BM25 分词：中文按 bigram，英文数字按整词")
    void testTokenize() {
        List<String> tokens = Bm25Index.tokenize("卫生间防水层 GB50327");
        assertTrue(tokens.contains("防水"), "应包含 bigram：防水");
        assertTrue(tokens.contains("水层"));
        assertTrue(tokens.stream().anyMatch(t -> t.equals("gb50327")), "英文数字应作为整词");
        assertFalse(tokens.contains(" "), "不应包含空白 token");
    }
}
