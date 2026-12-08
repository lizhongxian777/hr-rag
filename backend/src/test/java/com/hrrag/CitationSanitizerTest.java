package com.hrrag;

import com.hrrag.rag.CitationSanitizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 引用编号清洗单元测试。
 *
 * <p>背景：实测中 qwen-plus 偶尔会在只有 6 条参考资料时输出 {@code [9]}。
 * 前端溯源面板按编号渲染，越界编号点击后无对应原文，用户会认为系统"编造依据"。
 * 这里固化几条典型用例，防止后续改动把这层兜底逻辑弄丢。</p>
 */
class CitationSanitizerTest {

    @Test
    @DisplayName("合法编号原样保留，不做任何改动")
    void keepsValidCitations() {
        String text = "淋浴区上翻不小于1800mm[1]，其余墙面不小于300mm[2]。";

        CitationSanitizer.Result r = CitationSanitizer.sanitize(text, 6);

        assertEquals(text, r.text());
        assertEquals(0, r.removed());
    }

    @Test
    @DisplayName("越界编号被删除，正文其余内容不变")
    void removesOutOfRangeCitation() {
        CitationSanitizer.Result r = CitationSanitizer.sanitize("甲醛限值为0.07mg/m³[9]。", 6);

        assertEquals("甲醛限值为0.07mg/m³。", r.text());
        assertEquals(1, r.removed());
    }

    @Test
    @DisplayName("同一组内的多个编号逐个校验，只保留合法部分")
    void filtersMixedGroup() {
        CitationSanitizer.Result r = CitationSanitizer.sanitize("见规范[1,9]与[2，7]。", 6);

        assertEquals("见规范[1]与[2]。", r.text());
        assertEquals(2, r.removed());
    }

    @Test
    @DisplayName("整组都越界时整组删除，不留空括号")
    void removesWholeInvalidGroup() {
        CitationSanitizer.Result r = CitationSanitizer.sanitize("结论如下[7,8]。", 6);

        assertEquals("结论如下。", r.text());
        assertEquals(2, r.removed());
    }

    @Test
    @DisplayName("没有引用编号时原样返回")
    void noCitationUntouched() {
        String text = "资料不足，无法回答。";

        CitationSanitizer.Result r = CitationSanitizer.sanitize(text, 0);

        assertEquals(text, r.text());
        assertEquals(0, r.removed());
    }

    @Test
    @DisplayName("空输入不抛异常")
    void handlesNullAndEmpty() {
        assertEquals(null, CitationSanitizer.sanitize(null, 3).text());
        assertEquals("", CitationSanitizer.sanitize("", 3).text());
    }

    @Test
    @DisplayName("无参考资料时任何编号都视为越界")
    void noContextMeansNoValidCitation() {
        CitationSanitizer.Result r = CitationSanitizer.sanitize("依据规范[1]，应做闭水试验。", 0);

        assertEquals("依据规范，应做闭水试验。", r.text());
        assertEquals(1, r.removed());
    }
}
