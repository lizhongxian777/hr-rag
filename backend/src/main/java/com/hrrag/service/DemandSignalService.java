package com.hrrag.service;

import com.hrrag.mapper.DemandSignalMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 业主需求信号采集（V2.8）。
 *
 * <p><b>隐私边界：</b>只把提问归类成有限枚举的「场景 / 品类 / 预算档 / 户型 / 风格 / 话题词」，
 * 按天累加计数；<b>不落提问原文、不落用户 ID、不落会话 ID</b>。商家看板看到的是
 * 「近 7 天防水类问题 12 次」，无法还原到「谁问了什么」。</p>
 *
 * <p>采集失败只记 warn、绝不影响主问答链路 —— 统计是旁路能力，不能让业主问不了问题。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DemandSignalService {

    private final DemandSignalMapper signalMapper;

    /** 场景词 → 归一化分组值（顺序敏感，先匹配更具体的） */
    private static final Map<String, String> SCENE = new LinkedHashMap<>();
    /** 品类 / 材料词 → 归一化分组值 */
    private static final Map<String, String> CATEGORY = new LinkedHashMap<>();
    private static final Map<String, String> STYLE = new LinkedHashMap<>();
    private static final Map<String, String> LAYOUT = new LinkedHashMap<>();
    /** 话题词（高频问题维度） */
    private static final Map<String, String> TOPIC = new LinkedHashMap<>();

    private static final Pattern BUDGET = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*万");
    private static final Pattern AREA = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(?:㎡|平米|平方米|平方|平)");

    static {
        SCENE.put("卫生间", "卫生间");
        SCENE.put("卫浴", "卫生间");
        SCENE.put("防水", "防水");
        SCENE.put("屋面", "屋面");
        SCENE.put("地下室", "地下室");
        SCENE.put("厨房", "厨房");
        SCENE.put("泥木", "泥木");
        SCENE.put("瓦工", "泥木");
        SCENE.put("贴砖", "瓷砖");
        SCENE.put("瓷砖", "瓷砖");
        SCENE.put("油漆", "油漆");
        SCENE.put("涂饰", "油漆");
        SCENE.put("墙面", "墙面");
        SCENE.put("吊顶", "吊顶");
        SCENE.put("电气", "电气");
        SCENE.put("插座", "电气");
        SCENE.put("电路", "电气");
        SCENE.put("给排水", "给排水");
        SCENE.put("水管", "给排水");
        SCENE.put("地暖", "采暖");
        SCENE.put("采暖", "采暖");
        SCENE.put("软装", "软装");
        SCENE.put("验收", "验收");
        SCENE.put("竣工", "验收");
        SCENE.put("蓄水试验", "验收");

        CATEGORY.put("防水涂料", "涂料");
        CATEGORY.put("乳胶漆", "涂料");
        CATEGORY.put("涂料", "涂料");
        CATEGORY.put("卷材", "卷材");
        CATEGORY.put("板材", "板材");
        CATEGORY.put("五金", "五金");
        CATEGORY.put("地板", "地板");
        CATEGORY.put("门窗", "门窗");
        CATEGORY.put("灯具", "灯具");
        CATEGORY.put("洁具", "洁具");
        CATEGORY.put("橱柜", "橱柜");

        STYLE.put("极简", "极简");
        STYLE.put("原木", "原木");
        STYLE.put("新中式", "新中式");
        STYLE.put("奶油风", "奶油风");
        STYLE.put("现代简约", "现代简约");

        LAYOUT.put("小户型", "小户型");
        LAYOUT.put("一居", "小户型");
        LAYOUT.put("两居", "小户型");
        LAYOUT.put("复式", "大户型");
        LAYOUT.put("别墅", "大户型");
        LAYOUT.put("大户型", "大户型");
        LAYOUT.put("三居", "通用户型");
        LAYOUT.put("四居", "通用户型");

        TOPIC.put("预算", "预算");
        TOPIC.put("报价", "预算");
        TOPIC.put("多少钱", "预算");
        TOPIC.put("造价", "预算");
        TOPIC.put("验收", "验收");
        TOPIC.put("蓄水", "验收");
        TOPIC.put("防水", "防水");
        TOPIC.put("材料", "材料");
        TOPIC.put("环保", "环保");
        TOPIC.put("甲醛", "环保");
        TOPIC.put("施工", "施工");
        TOPIC.put("工期", "施工");
        TOPIC.put("售后", "售后");
        TOPIC.put("维权", "售后");
        TOPIC.put("保修", "售后");
        TOPIC.put("风格", "风格");
        TOPIC.put("户型", "户型");
        TOPIC.put("漏水", "渗漏");
        TOPIC.put("开裂", "开裂");
    }

    /** 每次业主提问调用一次；异常降级，不抛给上层 */
    public void record(String question) {
        if (question == null || question.isBlank()) {
            return;
        }
        try {
            LocalDate today = LocalDate.now();
            String q = question.trim();
            // 1）话题词：一问只记一条 QUESTION，保证 sampleSize 与 trend 的问题量不被重复计数
            String topic = firstMatch(q, TOPIC, "其他咨询");
            bump(today, "QUESTION", topic, 1, 0);
            // 2）其余维度各记一条，用于 Top 排名（不计入总问题数）
            String scene = firstMatch(q, SCENE, null);
            if (scene != null) {
                bump(today, "SCENE", scene, 1, 0);
            }
            String category = firstMatch(q, CATEGORY, null);
            if (category != null) {
                bump(today, "CATEGORY", category, 1, 0);
            }
            String budget = budgetBand(q);
            if (budget != null) {
                bump(today, "BUDGET", budget, 1, 0);
            }
            String layout = firstMatch(q, LAYOUT, null);
            if (layout == null) {
                Matcher area = AREA.matcher(q);
                if (area.find()) {
                    try {
                        double v = Double.parseDouble(area.group(1));
                        layout = v < 90 ? "小户型" : (v >= 160 ? "大户型" : "通用户型");
                    } catch (NumberFormatException ignored) {
                        // 面积解析失败就不记该维度
                    }
                }
            }
            if (layout != null) {
                bump(today, "LAYOUT", layout, 1, 0);
            }
            String style = firstMatch(q, STYLE, null);
            if (style != null) {
                bump(today, "STYLE", style, 1, 0);
            }
        } catch (DataAccessException | IllegalArgumentException e) {
            log.warn("需求信号采集失败（不影响问答）：{}", e.getMessage());
        }
    }

    /** 商品点击：按品类累加点击数，不含任何用户身份与提问内容 */
    public void click(String category) {
        if (category == null || category.isBlank()) {
            return;
        }
        try {
            bump(LocalDate.now(), "CATEGORY", category.trim(), 0, 1);
        } catch (DataAccessException e) {
            log.warn("点击信号采集失败（不影响跳转）：{}", e.getMessage());
        }
    }

    private void bump(LocalDate day, String dimension, String value, int questions, int clicks) {
        if (value == null || value.length() > 80) {
            return;
        }
        signalMapper.bump(day, dimension, value, questions, clicks);
    }

    private static String firstMatch(String text, Map<String, String> dict, String fallback) {
        for (Map.Entry<String, String> e : dict.entrySet()) {
            if (text.contains(e.getKey())) {
                return e.getValue();
            }
        }
        return fallback;
    }

    private static String budgetBand(String text) {
        Matcher m = BUDGET.matcher(text);
        if (!m.find()) {
            return null;
        }
        try {
            double wan = Double.parseDouble(m.group(1));
            if (wan <= 5) {
                return "≤5万";
            }
            if (wan <= 15) {
                return "5–15万";
            }
            if (wan <= 30) {
                return "15–30万";
            }
            return "≥30万";
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
