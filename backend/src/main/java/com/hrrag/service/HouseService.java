package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.dto.Requests;
import com.hrrag.entity.HouseAdvice;
import com.hrrag.entity.UserHouse;
import com.hrrag.mapper.HouseAdviceMapper;
import com.hrrag.mapper.UserHouseMapper;
import com.hrrag.rag.RagQaService;
import com.hrrag.security.LoginUser;
import com.hrrag.security.SecurityUtils;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * "我的房屋"档案服务：登记房屋参数 → 问答时注入个性化上下文 → 生成装修建议。
 *
 * <p><b>与 RAG 的集成方式：</b>档案不改变检索链路（检索仍按问题本身进行），
 * 只在<b>生成阶段</b>把房屋参数以"用户档案"段落拼进提示词，
 * 让模型把国标条文落到用户的具体户型/面积/预算上；带档案的回答不走语义缓存，防止串味。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HouseService {

    private final UserHouseMapper houseMapper;
    private final HouseAdviceMapper adviceMapper;
    private final RagQaService ragQaService;
    private final ObjectMapper objectMapper;

    /* ------------------------------ CRUD ------------------------------ */

    public List<Views.HouseView> myHouses() {
        Long userId = SecurityUtils.currentUserId();
        return houseMapper.selectList(Wrappers.<UserHouse>lambdaQuery()
                        .eq(UserHouse::getUserId, userId)
                        .orderByAsc(UserHouse::getHouseType)
                        .orderByDesc(UserHouse::getIsDefault)
                        .orderByDesc(UserHouse::getId))
                .stream().map(Views.HouseView::of).toList();
    }

    public Long save(Requests.HouseSaveReq req) {
        Long userId = SecurityUtils.currentUserId();
        if (!List.of("BUILT", "EXPECTED").contains(req.houseType())) {
            throw new BizException(ResultCode.BAD_REQUEST, "房屋类型只支持 BUILT（已建成）/ EXPECTED（期望房屋）");
        }
        UserHouse house = new UserHouse();
        house.setUserId(userId);
        house.setHouseType(req.houseType());
        house.setLocation(trimOrNull(req.location()));
        house.setArea(req.area());
        house.setLayout(trimOrNull(req.layout()));
        house.setFloorInfo(trimOrNull(req.floorInfo()));
        house.setBudgetWan(req.budgetWan());
        house.setNotes(trimOrNull(req.notes()));
        boolean isDefault = !Integer.valueOf(0).equals(req.isDefault());
        house.setIsDefault(isDefault ? 1 : 0);
        houseMapper.insert(house);
        if (isDefault) {
            clearOtherDefaults(userId, house.getHouseType(), house.getId());
        }
        return house.getId();
    }

    public void update(Long id, Requests.HouseSaveReq req) {
        UserHouse house = requireOwned(id);
        house.setHouseType(List.of("BUILT", "EXPECTED").contains(req.houseType())
                ? req.houseType() : house.getHouseType());
        house.setLocation(trimOrNull(req.location()));
        house.setArea(req.area());
        house.setLayout(trimOrNull(req.layout()));
        house.setFloorInfo(trimOrNull(req.floorInfo()));
        house.setBudgetWan(req.budgetWan());
        house.setNotes(trimOrNull(req.notes()));
        boolean isDefault = !Integer.valueOf(0).equals(req.isDefault());
        house.setIsDefault(isDefault ? 1 : 0);
        houseMapper.updateById(house);
        if (isDefault) {
            clearOtherDefaults(house.getUserId(), house.getHouseType(), house.getId());
        }
    }

    public void delete(Long id) {
        requireOwned(id);
        houseMapper.deleteById(id);
    }

    /* ------------------------------ 个性化 ------------------------------ */

    /**
     * 用户问答默认上下文：优先已建成房屋，其次期望房屋；都取各自的默认档案，
     * 没有默认就取最新一条。没有登记任何房屋返回 null（问答行为与从前完全一致）。
     */
    public String contextFor(Long userId) {
        UserHouse house = pickDefault(userId);
        return house == null ? null : profileOf(house);
    }

    /**
     * 生成完整装修建议：把房屋参数组题走标准 RAG（国标溯源），落库保存后返回。
     *
     * <p>落库动机：一次生成约 10s 且消耗 token，用户回看历史不应再付一次成本；
     * 溯源同时存快照，房屋档案后续被改也不影响历史建议的可信度。</p>
     */
    public Views.HouseAdviceView advice(Long id) {
        UserHouse house = requireOwned(id);
        String profile = profileOf(house);
        String question = "我的房屋情况：" + profile
                + "。请为我梳理装修全流程的关键注意事项，按水电改造、防水工程、瓦工木工、"
                + "油饰涂装、竣工验收各阶段分别说明工艺要求与验收要点。";
        RagQaService.Answer answer = ragQaService.answer(question, profile);
        // 引用序号与相关度分数必须完整带上：前端溯源面板靠 rankNo 对齐正文 [n]，
        // 靠 score 显示"相关度 0.xxx"，缺一个就会出现"相关度 -"或编号错位
        List<Views.SourceView> sources = new ArrayList<>();
        for (int i = 0; i < answer.sources().size(); i++) {
            var h = answer.sources().get(i);
            sources.add(new Views.SourceView(i + 1, h.chunkId(), h.docId(), h.docTitle(), h.docNo(),
                    h.content(), java.math.BigDecimal.valueOf(h.score()), h.url()));
        }

        HouseAdvice record = new HouseAdvice();
        record.setUserId(SecurityUtils.currentUserId());
        record.setHouseId(house.getId());
        record.setHouseProfile(profile);
        record.setQuestion(question);
        record.setAnswer(answer.text());
        record.setModel(answer.model());
        record.setLatencyMs(answer.latencyMs());
        record.setSourcesJson(writeSources(sources));
        adviceMapper.insert(record);
        log.info("房屋建议[{}]已保存：房屋={}，溯源{}条，{}字", record.getId(), house.getId(),
                sources.size(), answer.text() == null ? 0 : answer.text().length());
        return toView(record);
    }

    /** 该房屋最近一次建议（没有则返回 null，前端据此决定"直接展示"还是"首次生成"） */
    public Views.HouseAdviceView latestAdvice(Long houseId) {
        requireOwned(houseId);
        HouseAdvice latest = adviceMapper.selectOne(Wrappers.<HouseAdvice>lambdaQuery()
                .eq(HouseAdvice::getHouseId, houseId)
                .orderByDesc(HouseAdvice::getId)
                .last("LIMIT 1"));
        return latest == null ? null : toView(latest);
    }

    /** 该房屋的历史建议列表（摘要，最多 20 条） */
    public List<Views.HouseAdviceBrief> adviceHistory(Long houseId) {
        requireOwned(houseId);
        return adviceMapper.selectList(Wrappers.<HouseAdvice>lambdaQuery()
                        .eq(HouseAdvice::getHouseId, houseId)
                        .orderByDesc(HouseAdvice::getId)
                        .last("LIMIT 20"))
                .stream().map(a -> new Views.HouseAdviceBrief(a.getId(), a.getHouseId(), a.getHouseProfile(),
                        a.getModel(), a.getLatencyMs(), a.getAnswer() == null ? 0 : a.getAnswer().length(),
                        preview(a.getAnswer()), a.getCreateTime()))
                .toList();
    }

    /** 单条建议详情（历史记录点开查看） */
    public Views.HouseAdviceView adviceDetail(Long adviceId) {
        return toView(requireOwnedAdvice(adviceId));
    }

    public void deleteAdvice(Long adviceId) {
        HouseAdvice advice = requireOwnedAdvice(adviceId);
        adviceMapper.deleteById(advice.getId());
    }

    /* ------------------------------ 私有 ------------------------------ */

    /** 实体 → 视图：sources_json 反序列化回 SourceView（历史建议也带完整溯源） */
    private Views.HouseAdviceView toView(HouseAdvice a) {
        return new Views.HouseAdviceView(a.getId(), a.getHouseId(), a.getHouseProfile(), a.getQuestion(),
                a.getAnswer(), a.getModel(), readSources(a.getSourcesJson()), a.getLatencyMs(), a.getCreateTime());
    }

    private String writeSources(List<Views.SourceView> sources) {
        try {
            return objectMapper.writeValueAsString(sources);
        } catch (Exception e) {
            log.warn("溯源快照序列化失败，历史建议将不带溯源: {}", e.getMessage());
            return "[]";
        }
    }

    private List<Views.SourceView> readSources(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Views.SourceView>>() {
            });
        } catch (Exception e) {
            log.warn("溯源快照反序列化失败: {}", e.getMessage());
            return List.of();
        }
    }

    private static String preview(String answer) {
        if (!StringUtils.hasText(answer)) {
            return "";
        }
        String flat = answer.replaceAll("\\s+", " ").trim();
        return flat.length() <= 80 ? flat : flat.substring(0, 80) + "…";
    }

    private HouseAdvice requireOwnedAdvice(Long adviceId) {
        HouseAdvice advice = adviceMapper.selectById(adviceId);
        if (advice == null) {
            throw new BizException(ResultCode.NOT_FOUND, "建议记录不存在");
        }
        LoginUser user = SecurityUtils.currentUser();
        if (!user.isAdmin() && !Objects.equals(advice.getUserId(), user.getId())) {
            throw new BizException(ResultCode.FORBIDDEN);
        }
        return advice;
    }

    /** 档案文本化：问答提示词注入用的格式 */
    private String profileOf(UserHouse h) {
        StringBuilder sb = new StringBuilder();
        sb.append("BUILT".equals(h.getHouseType()) ? "已建成房屋" : "期望房屋");
        if (StringUtils.hasText(h.getLocation())) {
            sb.append("，位于").append(h.getLocation());
        }
        if (h.getArea() != null) {
            sb.append("，建筑面积 ").append(h.getArea()).append("㎡");
        }
        if (StringUtils.hasText(h.getLayout())) {
            sb.append("，户型").append(h.getLayout());
        }
        if (StringUtils.hasText(h.getFloorInfo())) {
            sb.append("，楼层情况：").append(h.getFloorInfo());
        }
        if (h.getBudgetWan() != null) {
            sb.append("，装修预算约 ").append(h.getBudgetWan()).append(" 万元");
        }
        if (StringUtils.hasText(h.getNotes())) {
            sb.append("，特殊需求：").append(h.getNotes());
        }
        return sb.toString();
    }

    /** 挑一条问答默认档案：BUILT 默认 > EXPECTED 默认 > BUILT 最新 > EXPECTED 最新 */
    private UserHouse pickDefault(Long userId) {
        List<UserHouse> houses = houseMapper.selectList(Wrappers.<UserHouse>lambdaQuery()
                .eq(UserHouse::getUserId, userId)
                .orderByDesc(UserHouse::getIsDefault)
                .orderByDesc(UserHouse::getId));
        if (houses.isEmpty()) {
            return null;
        }
        return houses.stream().filter(h -> "BUILT".equals(h.getHouseType())).findFirst()
                .orElse(houses.get(0));
    }

    /** 同类型只允许一条默认档案（问答上下文必须唯一确定） */
    private void clearOtherDefaults(Long userId, String houseType, Long keepId) {
        houseMapper.update(null, Wrappers.<UserHouse>lambdaUpdate()
                .eq(UserHouse::getUserId, userId)
                .eq(UserHouse::getHouseType, houseType)
                .ne(UserHouse::getId, keepId)
                .set(UserHouse::getIsDefault, 0));
    }

    private UserHouse requireOwned(Long id) {
        UserHouse house = houseMapper.selectById(id);
        if (house == null) {
            throw new BizException(ResultCode.NOT_FOUND, "房屋档案不存在");
        }
        LoginUser user = SecurityUtils.currentUser();
        if (!user.isAdmin() && !Objects.equals(house.getUserId(), user.getId())) {
            throw new BizException(ResultCode.FORBIDDEN);
        }
        return house;
    }

    private static String trimOrNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }
}
