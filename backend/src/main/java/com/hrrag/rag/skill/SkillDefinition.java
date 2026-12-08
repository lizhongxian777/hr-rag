package com.hrrag.rag.skill;

import java.util.List;

/**
 * 内置技能定义（V2.7）。
 *
 * <p>技能是「结构化报告生成器」：声明参数 → 缺参追问 → 检索国标依据 → 大模型按固定 JSON 结构输出
 * → 落库快照 → 导出。与自由问答的区别是产物可复用、可对比、可导出，且每一步都带溯源。</p>
 *
 * @param estimate          是否包含经验估算（非国家标准），为 true 时报告强制附加免责声明
 * @param needRag           是否必须命中知识库依据（为 true 时检索不到依据不生成报告，防幻觉）
 * @param reportInstruction 该技能专属的输出结构要求，拼进用户提示词
 */
public record SkillDefinition(
        String code,
        String name,
        String description,
        String icon,
        String category,
        List<SkillParam> params,
        List<String> examples,
        List<String> keywords,
        boolean estimate,
        boolean needRag,
        String reportInstruction) {

    /** 技能参数：前端据此动态渲染表单，后端据此做「缺参追问」 */
    public record SkillParam(String key, String label, String type, boolean required,
                             List<String> options, String placeholder, String unit, String ask) {

        public static SkillParam text(String key, String label, boolean required, String placeholder, String ask) {
            return new SkillParam(key, label, "text", required, List.of(), placeholder, null, ask);
        }

        public static SkillParam number(String key, String label, boolean required, String unit, String ask) {
            return new SkillParam(key, label, "number", required, List.of(), null, unit, ask);
        }

        public static SkillParam select(String key, String label, boolean required,
                                        List<String> options, String ask) {
            return new SkillParam(key, label, "select", required, options, null, null, ask);
        }
    }
}
