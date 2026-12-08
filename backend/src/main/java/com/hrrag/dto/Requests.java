package com.hrrag.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * 所有请求体 DTO 集中定义（Java 17 record）。
 *
 * <p>集中放置的原因：请求体字段少、生命周期短，按模块拆成几十个文件反而降低可读性；
 * 答辩时对照本文件即可看清全部入参契约。Controller 中通过 {@code Requests.XxxReq} 引用。</p>
 */
public final class Requests {

    private Requests() {
    }

    /** 登录 */
    public record LoginReq(
            @NotBlank(message = "账号不能为空") String username,
            @NotBlank(message = "密码不能为空") String password) {
    }

    /* ---------------- V2.6 账号自助体系 ---------------- */

    /** 注册户主（角色由后端硬编码为 OWNER，绝不接受前端传 roleCode） */
    public record RegisterReq(
            @NotBlank(message = "账号不能为空") @Size(min = 3, max = 50, message = "账号长度 3-50") String username,
            @NotBlank(message = "密码不能为空") @Size(min = 6, max = 32, message = "密码长度 6-32") String password,
            @NotBlank(message = "请再次输入密码") String confirmPassword,
            String realName,
            @Pattern(regexp = "^$|^1[3-9]\\d{9}$", message = "手机号格式不正确") String phone,
            @NotBlank(message = "邮箱不能为空") @Email(message = "邮箱格式不正确") String email,
            @NotBlank(message = "验证码不能为空") String code) {
    }

    /** 发送动态验证码（匿名：REGISTER / RESET_PASSWORD） */
    public record CodeSendReq(
            @NotBlank(message = "场景不能为空") String scene,
            @NotBlank(message = "邮箱不能为空") @Email(message = "邮箱格式不正确") String target,
            String username) {
    }

    /** 忘记密码第二步：校验验证码并换取一次性重置凭据 */
    public record CodeVerifyReq(
            @NotBlank(message = "账号不能为空") String username,
            @NotBlank(message = "邮箱不能为空") @Email(message = "邮箱格式不正确") String email,
            @NotBlank(message = "验证码不能为空") String code) {
    }

    /** 忘记密码第三步：凭重置凭据设置新密码 */
    public record PasswordResetReq(
            @NotBlank(message = "账号不能为空") String username,
            @NotBlank(message = "邮箱不能为空") @Email(message = "邮箱格式不正确") String email,
            @NotBlank(message = "重置凭据不能为空") String resetToken,
            @NotBlank(message = "新密码不能为空") @Size(min = 6, max = 32, message = "密码长度 6-32") String newPassword,
            @NotBlank(message = "请再次输入新密码") String confirmPassword) {
    }

    /** 自助修改本人手机号 / 邮箱（不发短信：手机号用登录密码，邮箱用邮件验证码） */
    public record ProfileUpdateReq(
            @Pattern(regexp = "^$|^1[3-9]\\d{9}$", message = "手机号格式不正确") String phone,
            @Email(message = "邮箱格式不正确") String email,
            String code,
            String password) {
    }

    /** 新增用户（管理员） */
    public record UserCreateReq(
            @NotBlank(message = "账号不能为空") @Size(min = 3, max = 50, message = "账号长度 3-50") String username,
            @NotBlank(message = "密码不能为空") @Size(min = 6, max = 32, message = "密码长度 6-32") String password,
            String realName,
            String phone,
            @Email(message = "邮箱格式不正确") String email,
            @NotBlank(message = "角色不能为空") String roleCode,
            Long merchantId,
            String remark) {
    }

    /** 修改用户基本信息 */
    public record UserUpdateReq(String realName, String phone, @Email(message = "邮箱格式不正确") String email, String remark) {
    }

    /** 重置密码 / 修改本人密码 */
    public record PasswordReq(@NotBlank(message = "新密码不能为空") @Size(min = 6, max = 32, message = "密码长度 6-32") String password) {
    }

    /** 启用/禁用 */
    public record StatusReq(@NotNull(message = "状态不能为空") @Min(0) @Max(1) Integer status) {
    }

    /** 分配角色 */
    public record RoleAssignReq(@NotNull(message = "角色不能为空") List<String> roleCodes) {
    }

    /** 修改文档元信息 */
    public record DocumentUpdateReq(String title, String docNo, String category) {
    }

    /** 文档审核 */
    public record DocumentReviewReq(@NotNull(message = "审核结果不能为空") Boolean pass, String remark) {
    }

    /** 切片编辑 */
    public record ChunkUpdateReq(@NotBlank(message = "切片内容不能为空") String content, Integer enabled) {
    }

    /** 新建爬虫任务 */
    public record CrawlTaskCreateReq(
            @NotBlank(message = "任务名称不能为空") String taskName,
            @NotBlank(message = "种子地址不能为空") String seedUrl,
            String allowDomain,
            String urlPattern,
            String category,
            String storageDir,
            @Min(value = 1, message = "至少抓取 1 页") Integer maxPages,
            @Min(value = 500, message = "请求间隔不得小于 500ms") Integer rateLimitMs) {
    }

    /** V2.5：AI 智能爬虫（只描述目标，不填网址） */
    public record SmartCrawlReq(
            @NotBlank(message = "请描述想爬取的内容") @Size(max = 200, message = "目标描述不超过 200 字") String goal,
            @Min(value = 1, message = "至少抓取 1 页") @Max(value = 10, message = "单次最多抓取 10 个候选页") Integer maxPages) {
    }

    /** 采集资源审核（通过时可修正标题、标准号、分类） */
    public record CrawlReviewReq(
            @NotNull(message = "审核结果不能为空") Boolean pass,
            String remark,
            String title,
            String docNo,
            String category) {
    }

    /** 提问 */
    public record AskReq(Long sessionId,
                         @NotBlank(message = "问题不能为空") @Size(max = 500, message = "问题不超过 500 字") String question,
                         /** 问答模式：standard 国标溯源（默认）/ hot 联网热点汇总 */
                         String mode,
                         /** 是否把"我的房屋"档案注入回答上下文（需已登记房屋） */
                         Boolean useHouse) {
    }

    /** 新建会话 */
    public record SessionCreateReq(String title) {
    }

    /* ------------------------------ V2：收藏 ------------------------------ */

    /**
     * 新增收藏。前端只需给"收藏什么"，标题与正文快照由服务端按 targetType 回查生成，
     * 避免客户端伪造内容（收藏是"可信快照"，不能由前端传正文）。
     */
    public record FavoriteAddReq(
            @NotBlank(message = "收藏类型不能为空") String targetType,
            @NotNull(message = "收藏对象不能为空") Long targetId,
            Long folderId,
            String note,
            String tags) {
    }

    /** 修改收藏（改备注/标签/移动分组） */
    public record FavoriteUpdateReq(Long folderId, String note, String tags) {
    }

    /** 新建/重命名收藏夹 */
    public record FolderReq(@NotBlank(message = "收藏夹名称不能为空") @Size(max = 30, message = "名称不超过 30 字") String name) {
    }

    /* ------------------------------ V2：大厅 ------------------------------ */

    /** 申请把某条回答公开到大厅（需管理员审核） */
    public record HallPublishReq(
            @NotNull(message = "请选择要公开的回答") Long messageId,
            String category,
            Boolean anonymous,
            String tags) {
    }

    /** 大厅审核 */
    public record HallReviewReq(
            @NotNull(message = "审核结果不能为空") Boolean pass,
            String remark,
            String category,
            Boolean featured) {
    }

    /** 举报 */
    public record HallReportReq(@NotBlank(message = "请填写举报理由") @Size(max = 200) String reason) {
    }

    /* ------------------------------ V2：存储与爬虫控制台 ------------------------------ */

    /** 修改全局存储根目录（仅超管） */
    public record StorageRootReq(@NotBlank(message = "存储目录不能为空") String rootPath) {
    }

    /** 修改任务的文件子目录（只接受相对路径） */
    public record CrawlTaskPathReq(String storageDir) {
    }

    /** 新增/编辑系统迭代日志 */
    public record ChangeLogReq(
            @NotBlank(message = "版本号不能为空") @Size(max = 20, message = "版本号不超过 20 字") String version,
            @NotBlank(message = "迭代标题不能为空") @Size(max = 100, message = "标题不超过 100 字") String title,
            @NotBlank(message = "变更内容不能为空") @Size(max = 5000, message = "内容不超过 5000 字") String content) {
    }

    /* ------------------------------ V2.5：我的房屋 ------------------------------ */

    /** 保存房屋档案 */
    public record HouseSaveReq(
            @NotBlank(message = "房屋类型不能为空") String houseType,
            String location,
            @Min(value = 10, message = "面积至少 10㎡") @Max(value = 2000, message = "面积不超过 2000㎡") java.math.BigDecimal area,
            @Size(max = 50, message = "户型不超过 50 字") String layout,
            @Size(max = 100, message = "楼层信息不超过 100 字") String floorInfo,
            @Min(0) @Max(value = 9999, message = "预算不超过 9999 万") java.math.BigDecimal budgetWan,
            @Size(max = 500, message = "备注不超过 500 字") String notes,
            Integer isDefault) {
    }

    /* ------------------------------ V2.7：内置技能 ------------------------------ */

    /**
     * 执行内置技能。
     *
     * <p>{@code skillCode} 为空时用问题自动识别；{@code runId} 非空表示对上一次
     * 「缺参追问」续跑，会合并已收集参数而不是重新开一份报告。</p>
     */
    public record SkillRunReq(
            String skillCode,
            @Size(max = 500, message = "补充问题不超过 500 字") String question,
            Map<String, Object> params,
            Long runId,
            Boolean useHouse,
            Long sessionId) {
    }

    /* ------------------------------ V2.8：商家 / 商城 ------------------------------ */

    /** 商家入驻申请（匿名可提交，服务端做防刷与状态机校验） */
    public record MerchantApplyReq(
            @NotBlank(message = "企业名称不能为空") @Size(max = 200, message = "企业名称不超过 200 字") String name,
            @Size(max = 64, message = "统一社会信用代码不超过 64 字") String creditCode,
            @Size(max = 64, message = "主营品类不超过 64 字") String category,
            @NotBlank(message = "联系人不能为空") @Size(max = 64, message = "联系人不超过 64 字") String contactName,
            @NotBlank(message = "联系电话不能为空") @Size(max = 32, message = "联系电话不超过 32 字") String contactPhone,
            @Size(max = 128, message = "联系邮箱不超过 128 字") String contactEmail,
            @Size(max = 1000, message = "店铺简介不超过 1000 字") String intro,
            @Size(max = 500, message = "资质附件路径不超过 500 字") String qualificationUrl) {
    }

    /** 管理端审核入驻；pass=true 且给出账号密码时顺带创建 MERCHANT 账号 */
    public record MerchantAuditReq(
            @NotNull(message = "审核结果不能为空") Boolean pass,
            @Size(max = 500, message = "原因不超过 500 字") String reason,
            Boolean createAccount,
            @Size(max = 50, message = "账号不超过 50 字") String username,
            @Size(max = 32, message = "密码不超过 32 字") String password) {
    }

    /** 停用 / 恢复商家 */
    public record MerchantToggleReq(
            @NotNull(message = "启停状态不能为空") Boolean enabled,
            @Size(max = 500, message = "原因不超过 500 字") String reason) {
    }

    /** 商品场景标签（五维：SCENE/MATERIAL/BUDGET/LAYOUT/STYLE） */
    public record ProductTagReq(String tagType, @Size(max = 64, message = "标签值不超过 64 字") String tagValue) {
    }

    /** 商家新增 / 编辑商品；tags 由服务端按当前商家重写，前端无法伪造别的商家商品 */
    public record ProductSaveReq(
            @NotBlank(message = "商品标题不能为空") @Size(max = 200, message = "标题不超过 200 字") String title,
            @Size(max = 64, message = "品类不超过 64 字") String category,
            @Size(max = 100, message = "规格不超过 100 字") String spec,
            java.math.BigDecimal priceMin,
            java.math.BigDecimal priceMax,
            @Size(max = 500, message = "详情链接不超过 500 字") String detailUrl,
            @Size(max = 500, message = "图片链接不超过 500 字") String imageUrl,
            @Size(max = 1000, message = "描述不超过 1000 字") String description,
            List<ProductTagReq> tags) {
    }

    /** 商品审核 */
    public record ProductAuditReq(
            @NotNull(message = "审核结果不能为空") Boolean pass,
            @Size(max = 500, message = "原因不超过 500 字") String reason) {
    }

    /** 商品详情点击埋点（只记行为，不记任何提问原文） */
    public record ProductClickReq(
            @NotNull(message = "商品 ID 不能为空") Long productId,
            Long messageId,
            @Size(max = 20) String source,
            @Size(max = 64) String scene,
            Integer position) {
    }

    /** 商家向 AI 询问业主需求趋势 */
    public record InsightReq(
            @NotBlank(message = "问题不能为空") @Size(max = 300, message = "问题不超过 300 字") String question,
            Integer days) {
    }

    /* ----------------------------- V2.9：业主-商家私聊 ----------------------------- */

    /** 业主发起会话：merchantId 必填；productId 为从商品详情带入的咨询上下文 */
    public record DmStartReq(@NotNull(message = "商家 ID 不能为空") Long merchantId,
                             Long productId,
                             @Size(max = 1000, message = "消息不超过 1000 字") String content) {
    }

    public record DmSendReq(@NotBlank(message = "消息内容不能为空")
                            @Size(max = 1000, message = "消息不超过 1000 字") String content) {
    }
}
