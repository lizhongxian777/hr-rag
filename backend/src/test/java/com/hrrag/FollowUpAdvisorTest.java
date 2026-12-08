package com.hrrag;

import com.hrrag.rag.FollowUpAdvisor;
import com.hrrag.rag.RetrievalHit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 追问建议生成器单元测试。
 *
 * <p>该组件是纯函数，可直接断言输出，不需要 Spring 容器、数据库或大模型；
 * 论文中的"可控生成"结论即以此为准。</p>
 */
class FollowUpAdvisorTest {

    private final FollowUpAdvisor advisor = new FollowUpAdvisor();

    private RetrievalHit hit(String docNo, String content) {
        return new RetrievalHit(1L, 10L, "住宅装饰装修工程施工规范", docNo, content, 0.9, "hybrid");
    }

    @Test
    @DisplayName("命中标准号：第一条追问顺着该标准继续问")
    void shouldAskWithinSameStandard() {
        List<String> result = advisor.suggest("卫生间防水翻边高度是多少？", List.of(hit("GB 50327-2001", "4.1.1 ...")));

        assertEquals(FollowUpAdvisor.MAX_SUGGESTIONS, result.size());
        assertTrue(result.get(0).contains("GB 50327-2001"), "第一条应围绕命中的标准追问，实际：" + result);
    }

    @Test
    @DisplayName("按意图命中：防水类问题给出防水相关追问，且不超过 3 条")
    void shouldMatchIntentRules() {
        List<String> result = advisor.suggest("闭水试验怎么做？", List.of());

        assertEquals(FollowUpAdvisor.MAX_SUGGESTIONS, result.size());
        assertTrue(result.stream().anyMatch(q -> q.contains("蓄水") || q.contains("阴角")),
                "应包含防水主题追问，实际：" + result);
    }

    @Test
    @DisplayName("不重复推荐：不会把用户刚问的问题原样返回")
    void shouldNotRepeatCurrentQuestion() {
        String question = "闭水试验的蓄水深度和持续时间分别是多少？";
        List<String> result = advisor.suggest(question, List.of());

        assertFalse(result.contains(question), "不应原样重复用户提问");
    }

    @Test
    @DisplayName("兜底：问题与规则无关时也返回可点击的通用问题")
    void shouldFallbackToDefaultQuestions() {
        List<String> result = advisor.suggest("你好", List.of());

        assertEquals(FollowUpAdvisor.MAX_SUGGESTIONS, result.size());
        assertTrue(result.stream().allMatch(q -> q.endsWith("？")), "兜底问题应为完整问句，实际：" + result);
    }

    @Test
    @DisplayName("边界：问题为空、召回为空时不抛异常")
    void shouldHandleEmptyInput() {
        assertDoesNotThrow(() -> advisor.suggest(null, null));
        assertDoesNotThrow(() -> advisor.suggest("", List.of()));
        assertEquals(FollowUpAdvisor.MAX_SUGGESTIONS, advisor.suggest(null, null).size());
    }
}
