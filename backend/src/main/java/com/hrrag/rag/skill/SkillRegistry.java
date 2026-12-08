package com.hrrag.rag.skill;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内置技能注册表 + 意图自动判断（V2.7 / 需求 S-01）。
 *
 * <p><b>为什么用规则而不是每次都问大模型：</b>意图判断发生在每条问答上，
 * 若额外调用一次 LLM 会增加延迟与成本，且结果不稳定。这里用「关键词加权 + 优先级」做
 * 可解释、可单测的轻量路由；技能广场允许显式指定 skillCode 覆盖自动判断结果。</p>
 *
 * <p>注册表只保存定义，不持有检索/模型依赖，因此可以被问答链路安全复用
 * （{@code ChatService} 只用它给出「建议调用的技能」卡片，不触发长报告生成）。</p>
 */
@Component
public class SkillRegistry {

    /** 并列得分时的判定优先级：意图越明确的技能越靠前 */
    private static final List<String> DETECT_PRIORITY = List.of(
            "AFTERSALE_GUARD", "BUDGET_PLAN", "ACCEPTANCE_CHECK",
            "CONSTRUCTION_PLAN", "MATERIAL_GUIDE", "STYLE_PLAN");

    private final Map<String, SkillDefinition> skills = new LinkedHashMap<>();

    public SkillRegistry() {
        register(new SkillDefinition(
                "BUDGET_PLAN", "装修预算分配", "按面积、户型与总预算，拆解硬装/主材/厨卫/软装等分项金额与占比，给出超支风险提示。",
                "Money", "预算",
                List.of(
                        SkillDefinition.SkillParam.number("area", "建筑面积", true, "㎡", "请问房屋建筑面积大约多少㎡？"),
                        SkillDefinition.SkillParam.number("budget", "装修总预算", true, "万元", "请问这次装修的总预算大约多少万元？"),
                        SkillDefinition.SkillParam.text("layout", "户型", false, "如三室两厅两卫", "如有需要，可以补充户型（如三室两厅）。"),
                        SkillDefinition.SkillParam.select("style", "装修风格", false,
                                List.of("现代简约", "原木风", "法式", "极简", "新中式", "未定"), "也可以告诉我偏好的装修风格。"),
                        SkillDefinition.SkillParam.select("includeAppliance", "是否包含家电", false,
                                List.of("包含", "不包含"), "预算里是否包含家电？")),
                List.of("89平三室 20万预算怎么分配", "15 万装修钱主要花在哪", "预算不够先砍哪一项"),
                List.of("预算", "多少钱", "分配", "花销", "造价", "费用", "报价", "超支", "万"),
                true, true,
                "输出 4~6 个分节：①按【计算结果】给出的八类分项做表格（分项/占比/金额区间/说明），不得改动金额数字；"
                        + "②结合规范说明哪些分项不能省（引用资料编号）；③按面积与预算档给出 3 条压缩成本但不降标准的建议；"
                        + "④列出 2~3 个最容易超支的环节。每个分节用 citeIds 标注引用编号，没有依据的分节 citeIds 留空数组。"));

        register(new SkillDefinition(
                "STYLE_PLAN", "风格与户型方案", "结合风格偏好、户型面积、采光楼层与预算，逐空间给出可落地的装修方案与取舍建议。",
                "Brush", "风格",
                List.of(
                        SkillDefinition.SkillParam.select("style", "期望风格", true,
                                List.of("现代简约", "原木风", "法式", "极简", "新中式", "奶油风"), "请问您偏好哪种装修风格？"),
                        SkillDefinition.SkillParam.text("layout", "户型", false, "如三室两厅", "方便的话补充一下户型。"),
                        SkillDefinition.SkillParam.number("area", "建筑面积", false, "㎡", "房屋建筑面积大约多少㎡？"),
                        SkillDefinition.SkillParam.number("budget", "预算", false, "万元", "预算大约多少万元？"),
                        SkillDefinition.SkillParam.text("members", "家庭成员", false, "如夫妻+老人+儿童", "家里常住成员有哪些（是否有老人/儿童）？")),
                List.of("小户型想法式风怎么落地", "原木风三室两厅配色与材料", "层高 2.6 米能做复杂吊顶吗"),
                List.of("风格", "搭配", "设计", "效果图", "原木", "法式", "奶油", "极简", "配色", "户型", "小户型", "层高", "吊顶"),
                false, true,
                "输出 4~6 个分节：①整体风格落地要点；②按客厅/主卧/厨房/卫生间/阳台逐空间给方案（用 checklist）；"
                        + "③与户型或层高冲突的取舍清单；④材料倾向与需核对的规范关注点（引用资料编号）；"
                        + "⑤给施工方的 3 条交付提醒。涉及规范要求的分节必须给 citeIds。"));

        register(new SkillDefinition(
                "MATERIAL_GUIDE", "材料清单与避坑", "按空间或施工阶段输出材料清单、关键性能指标、用量估算与常见坑位，附国标依据。",
                "ShoppingCart", "材料",
                List.of(
                        SkillDefinition.SkillParam.select("scene", "适用空间", true,
                                List.of("全屋", "卫生间", "厨房", "墙面", "地面", "阳台", "门窗"), "请问这份材料清单用于哪个空间？"),
                        SkillDefinition.SkillParam.text("category", "关注材料", false, "如乳胶漆/瓷砖/板材", "也可以指定重点关注的材料品类。"),
                        SkillDefinition.SkillParam.number("budget", "该空间预算", false, "万元", "这个空间的预算大约多少万元？")),
                List.of("卫生间防水材料怎么选", "乳胶漆 VOC 看哪个指标", "瓷砖和瓷片能互换吗"),
                List.of("材料", "板材", "瓷砖", "乳胶漆", "涂料", "选购", "避坑", "环保", "VOC", "甲醛", "防水材料", "五金", "地板"),
                false, true,
                "输出 4~5 个分节：①材料清单表格（品类/参考规格/关键性能指标/验收要点/依据编号）；"
                        + "②常见坑位 checklist（每条注明如何自查）；③按预算档给出可替代方案与适用边界；"
                        + "④进场验收时必查的资料与证件。所有涉及标准号、限量、性能数值的结论必须给 citeIds，"
                        + "资料没写的不要编造。"));

        register(new SkillDefinition(
                "CONSTRUCTION_PLAN", "施工节点排期", "按装修阶段输出工序、前后依赖、工期参考与隐蔽工程留证要求，可拆成待办。",
                "Calendar", "施工",
                List.of(
                        SkillDefinition.SkillParam.select("stage", "关注阶段", true,
                                List.of("全流程", "拆改", "水电", "防水", "泥木", "油漆", "安装", "竣工"), "请问想看哪个施工阶段？"),
                        SkillDefinition.SkillParam.number("area", "建筑面积", false, "㎡", "建筑面积大约多少㎡？")),
                List.of("水电改造完成后封槽前要验什么", "防水闭水试验做多久", "装修全流程工序怎么排"),
                List.of("施工", "工序", "节点", "排期", "工期", "闭水", "隐蔽工程", "水电改造", "拆改", "封槽", "进场", "防水"),
                false, true,
                "输出 4~5 个分节：①阶段工序表（阶段/关键工序/前置条件/工期参考/依据编号）；"
                        + "②本阶段必须留证的节点 checklist；③常见返工原因；④与下一阶段的交接检查项。"
                        + "工期为经验参考，必须写明「工期为经验估算，以合同与现场条件为准」。涉及规范的分节给 citeIds。"));

        register(new SkillDefinition(
                "ACCEPTANCE_CHECK", "竣工验收自查", "按空间生成可勾选的验收自查表：检查项、合格判据、依据条文与不合格处理。",
                "CircleCheck", "验收",
                List.of(
                        SkillDefinition.SkillParam.select("scope", "验收范围", true,
                                List.of("全屋", "卫生间", "厨房", "墙面", "地面", "门窗", "水电"), "请问要验收哪个范围？"),
                        SkillDefinition.SkillParam.select("stage", "验收时点", false,
                                List.of("隐蔽工程", "中期", "竣工交付", "质保到期前"), "是隐蔽工程验收还是竣工交付验收？")),
                List.of("卫生间防水验收看什么", "交付前墙面空鼓怎么查", "竣工验收自查清单"),
                List.of("验收", "自查", "竣工", "交付", "合格", "验房", "空鼓", "平整度", "闭水试验", "隐蔽验收"),
                false, true,
                "输出 4~5 个分节：①分空间验收 checklist（检查项/合格判据/依据编号/不合格处理）；"
                        + "②需要现场留证的照片清单；③常见争议项与复核方法；④整改复验流程（steps）。"
                        + "每条判据尽量给 citeIds；资料中没有明确数值时写「按合同约定或现行标准核对」，不得编数值。"));

        register(new SkillDefinition(
                "AFTERSALE_GUARD", "售后质保与责任界定", "针对渗水、开裂、空鼓等问题，输出排查路径、责任判断、留证清单与沟通步骤。",
                "Service", "售后",
                List.of(
                        SkillDefinition.SkillParam.text("issue", "问题现象", true, "如卫生间渗水、墙面开裂", "请描述一下出现的问题（部位 + 现象）。"),
                        SkillDefinition.SkillParam.text("months", "交付时长", false, "如 3 个月", "房子交付大概多久了？"),
                        SkillDefinition.SkillParam.text("warranty", "质保约定", false, "如防水 5 年", "合同里约定的质保期是多久（如有）？")),
                List.of("交付三个月卫生间渗水谁负责", "墙面开裂找物业还是施工方", "地板起拱怎么留证维权"),
                List.of("质保", "保修", "渗水", "漏水", "开裂", "空鼓", "维权", "责任", "投诉", "售后", "维修", "退", "纠纷", "赔偿"),
                false, true,
                "输出 4~5 个分节：①可能原因排查路径（steps，按最可能到最少见排序）；"
                        + "②责任主体判断表（情形/可能责任方/判断依据/需核实材料）；③留证清单 checklist；"
                        + "④沟通与申诉步骤（steps）；⑤依据条文（引用资料编号）。"
                        + "必须写明「本内容为一般性建议，不构成法律结论，请以合同约定与现行法规为准」。"));
    }

    private void register(SkillDefinition def) {
        skills.put(def.code(), def);
    }

    public List<SkillDefinition> all() {
        return List.copyOf(skills.values());
    }

    public SkillDefinition get(String code) {
        return code == null ? null : skills.get(code.toUpperCase());
    }

    /** 意图识别结果 */
    public record Detection(String code, String name, double confidence, List<String> matched, String reason) {
    }

    /**
     * 根据问题自动判断应调用的技能。命中 0 个关键词返回 null（保持普通问答，不打扰用户）。
     * 得分 = 命中关键词数（长短语额外 +1），同分按 {@link #DETECT_PRIORITY} 取意图更明确者。
     */
    public Detection detect(String question) {
        if (question == null || question.isBlank()) {
            return null;
        }
        String q = question.toLowerCase();
        Detection best = null;
        int bestScore = 0;
        int bestPriority = Integer.MAX_VALUE;
        for (SkillDefinition def : skills.values()) {
            List<String> matched = new ArrayList<>();
            int score = 0;
            for (String kw : def.keywords()) {
                if (q.contains(kw.toLowerCase())) {
                    matched.add(kw);
                    score += kw.length() >= 4 ? 2 : 1;
                }
            }
            if (score == 0) {
                continue;
            }
            int priority = DETECT_PRIORITY.indexOf(def.code());
            if (priority < 0) {
                priority = DETECT_PRIORITY.size();
            }
            if (score > bestScore || (score == bestScore && priority < bestPriority)) {
                bestScore = score;
                bestPriority = priority;
                double confidence = Math.min(0.96, 0.45 + 0.13 * score);
                best = new Detection(def.code(), def.name(), confidence, matched,
                        "识别到「" + String.join("、", matched) + "」，建议使用「" + def.name() + "」生成结构化报告");
            }
        }
        return best;
    }
}
