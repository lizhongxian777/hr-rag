package com.hrrag.rag;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 追问建议生成器（Follow-up Advisor）。
 *
 * <p><b>为什么不用大模型生成追问：</b>一次追问建议要额外一次 LLM 调用，端到端延迟会再增加 1–3 秒，
 * 而业主在问答后往往立刻需要"下一句"；同时追问属于引导性文案，一旦模型跑偏（例如问出知识库里
 * 根本没有的主题），用户点进去只会得到"未检索到"的体验。因此这里采用<b>领域规则模板</b>：
 * 依据「问题关键词」+「本轮召回条文所属标准」组合出 3 条最可能被继续追问的规范问题。</p>
 *
 * <p>三层策略，按下述顺序填充，去重后最多保留 {@value #MAX_SUGGESTIONS} 条：</p>
 * <ol>
 *   <li><b>上下文层</b>：命中了某本标准的条文，就顺着这本标准继续问（最贴近当前语境）；</li>
 *   <li><b>意图层</b>：按问题里的工艺关键词（防水/电气/瓦工/抹灰…）命中对应章节的高频追问；</li>
 *   <li><b>兜底层</b>：没有命中任何规则时，给出家装验收的通用高频问题，保证界面不出现空块。</li>
 * </ol>
 *
 * <p>该实现是纯函数式的（不依赖数据库与外部服务），因此可以在单元测试里直接断言输出，
 * 便于论文中作为"可控生成"的对照组说明。</p>
 */
@Slf4j
@Component
public class FollowUpAdvisor {

    /** 最多返回的追问条数：超过 3 条会让对话区显得拥挤 */
    public static final int MAX_SUGGESTIONS = 3;

    /**
     * 一条意图规则。
     *
     * @param keywords  触发关键词（命中任意一个即生效）
     * @param questions 该主题下的高频追问
     */
    private record Rule(String[] keywords, String[] questions) {
        boolean matches(String question) {
            for (String keyword : keywords) {
                if (question.contains(keyword)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** 家装场景下的意图规则表（可按业务继续扩充，不影响其他代码） */
    private static final List<Rule> RULES = List.of(
            new Rule(new String[]{"防水", "闭水", "蓄水", "渗漏", "卫生间", "厨房", "阳台"},
                    new String[]{
                            "防水层在地面与墙面交接的阴角、管根部位应怎么做附加层？",
                            "闭水试验的蓄水深度和持续时间分别是多少？",
                            "厨房和阳台这类有地漏的房间是否也必须做防水？"}),
            new Rule(new String[]{"电", "插座", "导线", "电线", "开槽", "配电", "漏电", "接地"},
                    new String[]{
                            "导线与燃气管、水管之间的最小安全距离是多少？",
                            "承重墙能不能横向开槽走线？",
                            "卫生间等潮湿场所的插座有什么特殊要求？"}),
            new Rule(new String[]{"瓷砖", "空鼓", "铺贴", "勾缝", "石材", "地砖"},
                    new String[]{
                            "墙地砖空鼓率的验收标准是多少？",
                            "瓷砖铺贴前需要泡水吗，留缝宽度怎么定？",
                            "石材地面铺贴后出现空鼓应该如何处理？"}),
            new Rule(new String[]{"抹灰", "平整", "垂直度", "墙面", "腻子", "乳胶漆"},
                    new String[]{
                            "墙面抹灰的平整度和垂直度允许偏差是多少？",
                            "腻子施工需要刮几遍，每遍间隔多久？",
                            "墙面开裂的常见原因和验收判定标准是什么？"}),
            new Rule(new String[]{"甲醛", "环保", "板材", "涂料", "材料", "污染"},
                    new String[]{
                            "室内装修材料的甲醛释放限量有哪些强制要求？",
                            "装修完成后室内空气质量检测应在什么条件下进行？",
                            "人造板材的环保等级如何区分？"}),
            new Rule(new String[]{"吊顶", "龙骨", "石膏板"},
                    new String[]{
                            "吊顶龙骨的间距和吊杆规格有什么要求？",
                            "石膏板接缝处应如何处理才能防止开裂？",
                            "吊顶工程验收需要检查哪些项目？"}),
            new Rule(new String[]{"合同", "报价", "增项", "预算", "验收", "工期"},
                    new String[]{
                            "住宅装饰装修合同的必备条款有哪些？",
                            "隐蔽工程验收应该在哪些节点进行？",
                            "装修增项应该怎样约定才不容易产生纠纷？"})
    );

    /** 兜底问题：与具体意图无关，但都是业主高频关注点 */
    private static final List<String> DEFAULT_QUESTIONS = List.of(
            "家装防水施工有哪些强制性条文要求？",
            "水电改造完成后需要做哪些验收？",
            "墙面与地面工程的验收标准分别是什么？");

    /**
     * 生成本轮回答后的追问建议。
     *
     * @param question 用户本轮提问
     * @param hits     本轮召回并重排后的条文（可为空，表示知识库未命中）
     * @return 1–3 条可直接点击提问的问题，按优先级排序
     */
    public List<String> suggest(String question, List<RetrievalHit> hits) {
        String text = question == null ? "" : question;
        Set<String> result = new LinkedHashSet<>();

        // 第一层：顺着命中的标准继续问——"GB 50327-2001 中还规定了哪些同类要求"
        String docNo = firstDocNo(hits);
        if (StringUtils.hasText(docNo)) {
            result.add(docNo + " 中还有哪些与此条相关的强制性要求？");
        }

        // 第二层：按问题意图匹配章节高频追问
        for (Rule rule : RULES) {
            if (result.size() >= MAX_SUGGESTIONS) {
                break;
            }
            if (!rule.matches(text)) {
                continue;
            }
            for (String candidate : rule.questions()) {
                if (result.size() >= MAX_SUGGESTIONS) {
                    break;
                }
                // 避免把用户刚问过的问题再推荐一遍
                if (!sameAsQuestion(candidate, text)) {
                    result.add(candidate);
                }
            }
        }

        // 第三层：兜底，保证永远有内容可点
        for (String candidate : DEFAULT_QUESTIONS) {
            if (result.size() >= MAX_SUGGESTIONS) {
                break;
            }
            if (!sameAsQuestion(candidate, text)) {
                result.add(candidate);
            }
        }

        List<String> list = new ArrayList<>(result);
        return list.size() > MAX_SUGGESTIONS ? list.subList(0, MAX_SUGGESTIONS) : list;
    }

    /** 取第一个有标准号的召回结果，用于构造"同标准追问" */
    private String firstDocNo(List<RetrievalHit> hits) {
        if (hits == null) {
            return null;
        }
        for (RetrievalHit hit : hits) {
            if (hit != null && StringUtils.hasText(hit.docNo())) {
                return hit.docNo().trim();
            }
        }
        return null;
    }

    /**
     * 判断候选问题是否与用户提问实质相同。
     * 采用"去掉标点与空白后互相包含"的粗略判定，避免推荐刚刚问过的内容。
     */
    private boolean sameAsQuestion(String candidate, String question) {
        String a = normalize(candidate);
        String b = normalize(question);
        if (a.isEmpty() || b.isEmpty()) {
            return false;
        }
        return a.contains(b) || b.contains(a);
    }

    private String normalize(String text) {
        return text.replaceAll("[\\s，。？！、；：“”‘’（）()?,.!;:]+", "");
    }
}
