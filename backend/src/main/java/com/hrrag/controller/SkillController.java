package com.hrrag.controller;

import com.hrrag.common.R;
import com.hrrag.dto.Requests;
import com.hrrag.service.SkillService;
import com.hrrag.vo.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 内置技能接口（V2.7）。
 *
 * <p>面向所有已登录用户（业主为主）；数据按当前登录人隔离，
 * 不额外要求权限码，避免管理员/知识库管理员因权限码缺失而被 403 挡住。</p>
 *
 * <p>导出为真实文件下载：前端用 fetch + Blob 读取（axios 拦截器会把非 JSON 响应当业务体解析，
 * 因此不走统一 request 封装）。</p>
 */
@Tag(name = "13-内置技能")
@RestController
@RequestMapping("/api/skills")
@RequiredArgsConstructor
public class SkillController {

    private final SkillService skillService;

    @Operation(summary = "技能目录（含参数定义，前端动态渲染表单）")
    @GetMapping
    public R<List<Views.SkillView>> list() {
        return R.ok(skillService.list());
    }

    @Operation(summary = "意图探测（只识别不执行）")
    @GetMapping("/detect")
    public R<Views.SkillDetectionView> detect(@RequestParam String question) {
        return R.ok(skillService.detect(question));
    }

    @Operation(summary = "执行技能：参数不齐返回 NEED_PARAMS，生成成功返回结构化报告")
    @PostMapping("/run")
    public R<Views.SkillRunResult> run(@Valid @RequestBody Requests.SkillRunReq req) {
        return R.ok(skillService.run(req));
    }

    @Operation(summary = "我的报告列表（最多 50 条）")
    @GetMapping("/runs")
    public R<List<Views.SkillRunBrief>> runs() {
        return R.ok(skillService.runs());
    }

    @Operation(summary = "报告详情（快照回看，不重新生成）")
    @GetMapping("/runs/{id}")
    public R<Views.SkillRunResult> detail(@PathVariable Long id) {
        return R.ok(skillService.detail(id));
    }

    @Operation(summary = "删除本人报告")
    @DeleteMapping("/runs/{id}")
    public R<Void> delete(@PathVariable Long id) {
        skillService.delete(id);
        return R.ok();
    }

    @Operation(summary = "导出报告（md / html，HTML 可浏览器打印为 PDF）")
    @GetMapping("/runs/{id}/export")
    public ResponseEntity<byte[]> export(@PathVariable Long id,
                                         @RequestParam(defaultValue = "md") String format) {
        SkillService.Export ex = skillService.export(id, format);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + ex.filename() + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.parseMediaType(ex.contentType()))
                .body(ex.body());
    }
}
