package com.hrrag;

import com.hrrag.rag.skill.ReportExporter;
import com.hrrag.rag.skill.SkillDefinition;
import com.hrrag.rag.skill.SkillRegistry;
import com.hrrag.rag.skill.SkillReport;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * V2.7 内置技能：意图路由与报告导出的纯函数回归（不启 Spring 容器、不调模型）。
 */
class SkillRegistryTest {

    private final SkillRegistry registry = new SkillRegistry();

    @Test
    void 技能目录完整且参数定义可用() {
        List<SkillDefinition> all = registry.all();
        assertTrue(all.size() >= 6, "至少提供 6 个内置技能");
        assertEquals(all.size(), all.stream().map(SkillDefinition::code).distinct().count(), "技能编码不得重复");
        for (SkillDefinition d : all) {
            assertNotNull(registry.get(d.code()));
            assertFalse(d.params().isEmpty(), d.code() + " 必须有参数定义");
            assertTrue(d.params().stream().anyMatch(SkillDefinition.SkillParam::required),
                    d.code() + " 至少需要一个必填参数，用于验证追问补齐");
            assertFalse(d.keywords().isEmpty(), d.code() + " 必须有意图关键词");
            assertTrue(d.reportInstruction().length() > 20);
        }
    }

    @Test
    void 预算类问题命中预算技能() {
        SkillRegistry.Detection d = registry.detect("89平三室两厅，20万预算怎么分配？");
        assertNotNull(d);
        assertEquals("BUDGET_PLAN", d.code());
        assertTrue(d.confidence() > 0.5);
        assertTrue(d.matched().contains("预算") || d.matched().contains("分配"));
    }

    @Test
    void 售后维权问题命中售后技能而非材料技能() {
        SkillRegistry.Detection d = registry.detect("交付三个月墙面开裂渗水，谁负责？");
        assertNotNull(d);
        assertEquals("AFTERSALE_GUARD", d.code(), "同时含『墙面』时，售后意图应优先于材料清单");
        assertTrue(d.matched().contains("开裂"));
    }

    @Test
    void 验收类问题必须能识别但不误判为预算() {
        SkillRegistry.Detection d = registry.detect("卫生间防水验收看什么？");
        assertNotNull(d);
        assertTrue(List.of("ACCEPTANCE_CHECK", "CONSTRUCTION_PLAN").contains(d.code()));
        assertNotEquals("BUDGET_PLAN", d.code());
    }

    @Test
    void 无关问题不打扰用户() {
        assertNull(registry.detect("今天天气怎么样"));
        assertNull(registry.detect(""));
        assertNull(registry.detect(null));
    }

    @Test
    void 显式技能编码与大小写容错() {
        assertEquals("MATERIAL_GUIDE", registry.get("material_guide").code());
        assertNull(registry.get("NOT_EXIST"));
    }

    @Test
    void markdown导出包含标题分节溯源与免责声明() {
        String md = ReportExporter.markdown(sample());
        assertTrue(md.contains("# 89㎡ 装修预算分配报告"));
        assertTrue(md.contains("## 1. 分项预算"));
        assertTrue(md.contains("| 基础施工 |"));
        assertTrue(md.contains("[1] 《住宅装饰装修工程施工规范》"));
        assertTrue(md.contains("相关度 0.812"));
        assertTrue(md.contains("经验估算"));
        assertTrue(md.contains("## 免责声明"));
    }

    @Test
    void html导出转义模型内容且可打印() {
        String html = ReportExporter.html(sampleWithHtml());
        assertTrue(html.contains("<!DOCTYPE html>"));
        assertTrue(html.contains("@media print"));
        assertFalse(html.contains("<script>alert(1)</script>"), "报告内容必须转义，防止导出 HTML 注入");
        assertTrue(html.contains("&lt;script&gt;"));
    }

    private static SkillReport sample() {
        return new SkillReport("BUDGET_PLAN", "装修预算分配", "89㎡ 装修预算分配报告",
                "总预算 20 万元，硬装占比偏高，建议预留 5% 预备金。",
                List.of(new SkillReport.Section("table", "分项预算",
                        List.of("分项", "占比", "金额"),
                        List.of(List.of("基础施工", "18%", "3.6 万元")),
                        List.of(), List.of(1))),
                List.of(new SkillReport.SourceRef(1, 11L, 3L, "住宅装饰装修工程施工规范",
                        "GB 50327", "防水层应分层施工", 0.812, null)),
                List.of("本报告由 AI 生成，仅供参考。", "金额属于经验估算，不是国家标准。"),
                true, "deepseek-chat", 1234L);
    }

    private static SkillReport sampleWithHtml() {
        SkillReport base = sample();
        return new SkillReport(base.skillCode(), base.skillName(), base.title(),
                "<script>alert(1)</script>", base.sections(), base.sources(),
                base.disclaimers(), base.estimate(), base.model(), base.latencyMs());
    }
}
