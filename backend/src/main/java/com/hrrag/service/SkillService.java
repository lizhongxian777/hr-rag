package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hrrag.common.BizException;
import com.hrrag.common.ResultCode;
import com.hrrag.dto.Requests;
import com.hrrag.entity.SkillRun;
import com.hrrag.entity.UserHouse;
import com.hrrag.mapper.SkillRunMapper;
import com.hrrag.mapper.UserHouseMapper;
import com.hrrag.rag.skill.ReportExporter;
import com.hrrag.rag.skill.SkillDefinition;
import com.hrrag.rag.skill.SkillOrchestrator;
import com.hrrag.rag.skill.SkillRegistry;
import com.hrrag.rag.skill.SkillReport;
import com.hrrag.security.LoginUser;
import com.hrrag.security.SecurityUtils;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 内置技能业务层（V2.7 / S-01~S-06、C-02、C-03、C-04）。
 *
 * <p>职责：技能目录与意图探测、参数收集与追问补齐、调用编排器生成结构化报告、
 * 运行快照落库/回看/删除、从快照导出 Markdown/HTML。所有数据按当前登录用户隔离。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SkillService {

    private static final Pattern AREA = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(?:㎡|平米|平方米|平方|平)");
    private static final Pattern BUDGET = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*万");
    private static final int MAX_RUNS = 50;

    private final SkillRegistry registry;
    private final SkillOrchestrator orchestrator;
    private final SkillRunMapper runMapper;
    private final UserHouseMapper houseMapper;
    private final HouseService houseService;
    private final ObjectMapper objectMapper;

    /* ------------------------------ 目录与探测 ------------------------------ */

    public List<Views.SkillView> list() {
        return registry.all().stream().map(Views.SkillView::of).toList();
    }

    public Views.SkillDetectionView detect(String question) {
        SkillRegistry.Detection d = registry.detect(question);
        return d == null ? null
                : new Views.SkillDetectionView(d.code(), d.name(), d.confidence(), d.matched(), d.reason());
    }

    /** 供 ChatService 生成「已识别技能」卡片（复用同一套判断逻辑，不额外调用模型） */
    public Views.SkillCard cardFor(String question) {
        SkillRegistry.Detection d = registry.detect(question);
        if (d == null) {
            return null;
        }
        return new Views.SkillCard(d.code(), d.name(), d.reason(), d.confidence(), question);
    }

    /* ------------------------------ 执行 ------------------------------ */

    public Views.SkillRunResult run(Requests.SkillRunReq req) {
        Long userId = SecurityUtils.currentUserId();
        String question = req.question() == null ? "" : req.question().trim();
        SkillDefinition skill = resolve(req.skillCode(), question);
        if (skill == null) {
            throw new BizException(ResultCode.BAD_REQUEST, "未识别到可用技能，请选择技能或补充问题描述");
        }

        // 参数优先级：续跑快照 < 本次表单 < 问题里可解析的数值 < 我的房屋档案（仅在显式开启时）
        Map<String, Object> params = new LinkedHashMap<>();
        SkillRun record = null;
        if (req.runId() != null) {
            record = requireOwned(req.runId());
            if (!Objects.equals(record.getSkillCode(), skill.code())) {
                throw new BizException(ResultCode.BAD_REQUEST, "续跑记录与当前技能不匹配");
            }
            params.putAll(readMap(record.getInputJson()));
        }
        if (req.params() != null) {
            req.params().forEach((k, v) -> {
                if (k != null && v != null && StringUtils.hasText(String.valueOf(v))) {
                    params.put(k, v);
                }
            });
        }
        extractFromQuestion(question, params);
        if (Boolean.TRUE.equals(req.useHouse())) {
            fillFromHouse(userId, params);
        }

        List<String> missing = new ArrayList<>();
        List<String> asks = new ArrayList<>();
        for (SkillDefinition.SkillParam p : skill.params()) {
            if (p.required() && !hasValue(params, p.key())) {
                missing.add(p.key());
                asks.add(StringUtils.hasText(p.ask()) ? p.ask() : "请补充【" + p.label() + "】");
            }
        }
        if (!missing.isEmpty()) {
            SkillRun pending = upsert(record, userId, skill, "NEED_PARAMS", params, null,
                    question, req.sessionId());
            return new Views.SkillRunResult(pending.getId(), "NEED_PARAMS", skill.code(), skill.name(),
                    "还缺 " + missing.size() + " 项参数，补充后点「继续执行」即可生成报告（不会消耗一次完整生成）",
                    missing, asks, params, null);
        }

        String houseProfile = Boolean.TRUE.equals(req.useHouse()) ? houseService.contextFor(userId) : null;
        SkillReport report = orchestrator.generate(skill, params, question, houseProfile);
        if (report == null) {
            SkillRun noHit = upsert(record, userId, skill, "NO_HIT", params, null, question, req.sessionId());
            return new Views.SkillRunResult(noHit.getId(), "NO_HIT", skill.code(), skill.name(),
                    "知识库中暂未检索到与该技能相关的规范依据。为避免误导，本次不生成报告；"
                            + "可换一个技能、补充施工部位或联系管理员补录相关标准。",
                    List.of(), List.of(), params, null);
        }
        SkillRun done = upsert(record, userId, skill, "DONE", params, report, question, req.sessionId());
        return new Views.SkillRunResult(done.getId(), "DONE", skill.code(), skill.name(),
                "结构化报告已生成，可导出 Markdown / HTML / 打印为 PDF",
                List.of(), List.of(), params, report);
    }

    /* ------------------------------ 历史与导出 ------------------------------ */

    public List<Views.SkillRunBrief> runs() {
        Long userId = SecurityUtils.currentUserId();
        return runMapper.selectList(Wrappers.<SkillRun>lambdaQuery()
                        .eq(SkillRun::getUserId, userId)
                        .eq(SkillRun::getStatus, "DONE")
                        .orderByDesc(SkillRun::getId)
                        .last("LIMIT " + MAX_RUNS))
                .stream().map(r -> {
                    SkillReport report = readReport(r.getReportJson());
                    return new Views.SkillRunBrief(r.getId(), r.getSkillCode(), r.getSkillName(), r.getStatus(),
                            report == null ? r.getSkillName() : report.title(), r.getModel(), r.getLatencyMs(),
                            Integer.valueOf(1).equals(r.getEstimate()), r.getCreateTime());
                }).toList();
    }

    public Views.SkillRunResult detail(Long id) {
        SkillRun r = requireOwned(id);
        SkillReport report = readReport(r.getReportJson());
        Map<String, Object> params = readMap(r.getInputJson());
        if ("DONE".equals(r.getStatus()) && report != null) {
            return new Views.SkillRunResult(r.getId(), "DONE", r.getSkillCode(), r.getSkillName(),
                    "历史报告（快照回看，不重新生成）", List.of(), List.of(), params, report);
        }
        return new Views.SkillRunResult(r.getId(), r.getStatus(), r.getSkillCode(), r.getSkillName(),
                "该次执行未生成报告", List.of(), List.of(), params, null);
    }

    public void delete(Long id) {
        SkillRun r = requireOwned(id);
        runMapper.deleteById(r.getId());
    }

    /** 导出结果：文件下载用，内容来自快照，不重新调用大模型 */
    public record Export(String filename, String contentType, byte[] body) {
    }

    public Export export(Long id, String format) {
        SkillRun r = requireOwned(id);
        if (!"DONE".equals(r.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "该记录没有可导出的报告");
        }
        SkillReport report = readReport(r.getReportJson());
        if (report == null) {
            throw new BizException(ResultCode.NOT_FOUND, "报告快照不存在或已损坏");
        }
        // 时间戳取自快照落库时间而非导出时刻：同一份报告反复导出的文件字节完全一致
        String generatedAt = r.getCreateTime() == null ? null
                : r.getCreateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        boolean html = "html".equalsIgnoreCase(format);
        String text = html ? ReportExporter.html(report, generatedAt)
                : ReportExporter.markdown(report, generatedAt);
        String ext = html ? "html" : "md";
        LocalDate day = r.getCreateTime() == null ? LocalDate.now() : r.getCreateTime().toLocalDate();
        String name = "skill_" + r.getSkillCode().toLowerCase() + "_" + r.getId() + "_"
                + day.format(DateTimeFormatter.ofPattern("yyyyMMdd")) + "." + ext;
        return new Export(name,
                html ? "text/html; charset=UTF-8" : "text/markdown; charset=UTF-8",
                text.getBytes(StandardCharsets.UTF_8));
    }

    /* ------------------------------ 私有 ------------------------------ */

    private SkillDefinition resolve(String skillCode, String question) {
        SkillDefinition explicit = registry.get(skillCode);
        if (explicit != null) {
            return explicit;
        }
        SkillRegistry.Detection d = registry.detect(question);
        return d == null ? null : registry.get(d.code());
    }

    /** 从自然语言里补面积与预算，减少一次追问；已有值不覆盖 */
    private void extractFromQuestion(String question, Map<String, Object> params) {
        if (!StringUtils.hasText(question)) {
            return;
        }
        if (!hasValue(params, "area")) {
            Matcher m = AREA.matcher(question);
            if (m.find()) {
                params.put("area", m.group(1));
            }
        }
        if (!hasValue(params, "budget")) {
            Matcher m = BUDGET.matcher(question);
            if (m.find()) {
                params.put("budget", m.group(1));
            }
        }
    }

    /** 「结合我的房屋」：把默认档案的面积/户型/预算补进参数（不覆盖用户已填值） */
    private void fillFromHouse(Long userId, Map<String, Object> params) {
        List<UserHouse> houses = houseMapper.selectList(Wrappers.<UserHouse>lambdaQuery()
                .eq(UserHouse::getUserId, userId)
                .orderByDesc(UserHouse::getIsDefault)
                .orderByDesc(UserHouse::getId));
        if (houses.isEmpty()) {
            return;
        }
        UserHouse h = houses.stream().filter(x -> "BUILT".equals(x.getHouseType())).findFirst()
                .orElse(houses.get(0));
        putIfAbsent(params, "area", h.getArea());
        putIfAbsent(params, "layout", h.getLayout());
        putIfAbsent(params, "budget", h.getBudgetWan());
    }

    private static void putIfAbsent(Map<String, Object> params, String key, Object value) {
        if (value != null && !hasValue(params, key)) {
            params.put(key, value);
        }
    }

    private static boolean hasValue(Map<String, Object> params, String key) {
        Object v = params.get(key);
        return v != null && StringUtils.hasText(String.valueOf(v));
    }

    private SkillRun upsert(SkillRun existing, Long userId, SkillDefinition skill, String status,
                            Map<String, Object> params, SkillReport report, String question, Long sessionId) {
        SkillRun r = existing == null ? new SkillRun() : existing;
        if (existing == null) {
            r.setUserId(userId);
            r.setSkillCode(skill.code());
            r.setSessionId(sessionId);
        }
        r.setSkillName(skill.name());
        r.setStatus(status);
        r.setInputJson(write(params));
        r.setReportJson(report == null ? null : write(report));
        r.setSourcesJson(report == null ? null : write(report.sources()));
        r.setQuestion(question);
        r.setModel(report == null ? null : report.model());
        r.setLatencyMs(report == null ? null : report.latencyMs());
        r.setEstimate(report != null && report.estimate() ? 1 : 0);
        if (existing == null) {
            runMapper.insert(r);
        } else {
            runMapper.updateById(r);
        }
        return r;
    }

    private SkillRun requireOwned(Long id) {
        SkillRun r = runMapper.selectById(id);
        if (r == null) {
            throw new BizException(ResultCode.NOT_FOUND, "技能运行记录不存在");
        }
        LoginUser user = SecurityUtils.currentUser();
        if (!user.isAdmin() && !Objects.equals(r.getUserId(), user.getId())) {
            throw new BizException(ResultCode.FORBIDDEN);
        }
        return r;
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("技能快照序列化失败: {}", e.getMessage());
            return "{}";
        }
    }

    private SkillReport readReport(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, SkillReport.class);
        } catch (Exception e) {
            log.warn("技能报告快照解析失败: {}", e.getMessage());
            return null;
        }
    }

    private Map<String, Object> readMap(String json) {
        if (!StringUtils.hasText(json)) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(json, new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, Object>>() {
            });
        } catch (Exception e) {
            log.warn("技能参数快照解析失败: {}", e.getMessage());
            return new LinkedHashMap<>();
        }
    }
}
