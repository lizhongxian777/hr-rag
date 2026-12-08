package com.hrrag.controller;

import com.hrrag.common.R;
import com.hrrag.dto.Requests;
import com.hrrag.service.HouseService;
import com.hrrag.vo.Views;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * "我的房屋"档案接口（V2.5）。
 *
 * <p>业务价值：把"通用国标问答"升级为"结合我家情况的个性化建议"——
 * 问答时可选择注入房屋档案；档案页可一键生成全流程装修建议（仍走国标溯源链路）。</p>
 */
@Tag(name = "12-我的房屋")
@RestController
@RequestMapping("/api/house")
@RequiredArgsConstructor
public class HouseController {

    private final HouseService houseService;

    @Operation(summary = "我的房屋档案列表")
    @GetMapping
    public R<List<Views.HouseView>> myHouses() {
        return R.ok(houseService.myHouses());
    }

    @Operation(summary = "新增房屋档案（BUILT 已建成 / EXPECTED 期望房屋）")
    @PostMapping
    public R<Long> save(@Valid @RequestBody Requests.HouseSaveReq req) {
        return R.ok(houseService.save(req));
    }

    @Operation(summary = "修改房屋档案")
    @PutMapping("/{id}")
    public R<Void> update(@PathVariable Long id, @Valid @RequestBody Requests.HouseSaveReq req) {
        houseService.update(id, req);
        return R.ok();
    }

    @Operation(summary = "删除房屋档案")
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        houseService.delete(id);
        return R.ok();
    }

    @Operation(summary = "基于该房屋生成装修全流程建议", description = "房屋参数组题 → 混合检索 → 生成带 [n] 引用的分阶段建议，并落库保存（回看不再重复生成）")
    @PostMapping("/{id}/advice")
    public R<Views.HouseAdviceView> advice(@PathVariable Long id) {
        return R.ok(houseService.advice(id));
    }

    @Operation(summary = "该房屋最近一次建议", description = "返回 null 表示还没生成过；前端据此决定直接展示还是首次生成")
    @GetMapping("/{id}/advice/latest")
    public R<Views.HouseAdviceView> latestAdvice(@PathVariable Long id) {
        return R.ok(houseService.latestAdvice(id));
    }

    @Operation(summary = "该房屋历史建议列表（摘要）")
    @GetMapping("/{id}/advices")
    public R<List<Views.HouseAdviceBrief>> adviceHistory(@PathVariable Long id) {
        return R.ok(houseService.adviceHistory(id));
    }

    @Operation(summary = "单条建议详情（含溯源快照）")
    @GetMapping("/advice/{adviceId}")
    public R<Views.HouseAdviceView> adviceDetail(@PathVariable Long adviceId) {
        return R.ok(houseService.adviceDetail(adviceId));
    }

    @Operation(summary = "删除一条历史建议")
    @DeleteMapping("/advice/{adviceId}")
    public R<Void> deleteAdvice(@PathVariable Long adviceId) {
        houseService.deleteAdvice(adviceId);
        return R.ok();
    }
}
