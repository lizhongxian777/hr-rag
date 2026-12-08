package com.hrrag.vo;

import com.hrrag.entity.*;
import com.hrrag.rag.skill.SkillReport;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 出参视图对象（与数据库实体解耦，避免把密码、路径等敏感字段直接暴露给前端）。
 */
public final class Views {

    private Views() {
    }

    /* ----------------------------- 用户 ----------------------------- */

    public record UserView(Long id, String username, String realName, String phone, String email,
                           Integer status, List<String> roles, List<String> roleNames,
                           LocalDateTime lastLoginTime, LocalDateTime createTime) {

        public static UserView of(SysUser u, List<String> roles) {
            return new UserView(u.getId(), u.getUsername(), u.getRealName(), u.getPhone(), u.getEmail(),
                    u.getStatus(), roles, roles.stream().map(Views::roleName).toList(),
                    u.getLastLoginTime(), u.getCreateTime());
        }
    }

    public record LoginView(String token, String tokenType, long expireIn, UserView user) {
    }

    /* ----------------------------- 文档 ----------------------------- */

    public record DocumentView(Long id, String title, String docNo, String category, String sourceType,
                               String sourceUrl, String fileName, String fileType, Long fileSize,
                               String status, String statusText, Integer chunkCount, Integer charCount,
                               String uploaderName, LocalDateTime reviewTime, String reviewRemark,
                               String errorMsg, LocalDateTime errorAt, LocalDateTime lastSuccessAt,
                               LocalDateTime createTime) {

        public static DocumentView of(KbDocument d) {
            return new DocumentView(d.getId(), d.getTitle(), d.getDocNo(), d.getCategory(), d.getSourceType(),
                    d.getSourceUrl(), d.getFileName(), d.getFileType(), d.getFileSize(),
                    d.getStatus(), docStatusText(d.getStatus()), d.getChunkCount(), d.getCharCount(),
                    d.getUploaderName(), d.getReviewTime(), d.getReviewRemark(), d.getErrorMsg(),
                    d.getErrorAt(), d.getLastSuccessAt(), d.getCreateTime());
        }
    }

    public record ChunkView(Long id, Long docId, String docTitle, String docNo, Integer chunkIndex,
                            String content, Integer charCount, Integer enabled, Integer embeddingStatus,
                            LocalDateTime updateTime) {

        public static ChunkView of(KbChunk c) {
            return new ChunkView(c.getId(), c.getDocId(), c.getDocTitle(), c.getDocNo(), c.getChunkIndex(),
                    c.getContent(), c.getCharCount(), c.getEnabled(), c.getEmbeddingStatus(), c.getUpdateTime());
        }
    }

    /* ----------------------------- 爬虫 ----------------------------- */

    public record CrawlTaskView(Long id, String taskName, String seedUrl, String allowDomain, String urlPattern,
                                String category, String storageDir, Integer maxPages, Integer rateLimitMs,
                                String status, String statusText, Integer fetchedCount, Integer savedCount,
                                Integer failCount, Integer skippedCount, String currentUrl,
                                LocalDateTime startTime, LocalDateTime endTime, String errorMsg,
                                String taskType, LocalDateTime createTime) {

        public static CrawlTaskView of(CrawlTask t) {
            return new CrawlTaskView(t.getId(), t.getTaskName(), t.getSeedUrl(), t.getAllowDomain(), t.getUrlPattern(),
                    t.getCategory(), t.getStorageDir(), t.getMaxPages(), t.getRateLimitMs(),
                    t.getStatus(), taskStatusText(t.getStatus()), t.getFetchedCount(), t.getSavedCount(),
                    t.getFailCount(), t.getSkippedCount(), t.getCurrentUrl(),
                    t.getStartTime(), t.getEndTime(), t.getErrorMsg(),
                    t.getTaskType() == null ? "MANUAL" : t.getTaskType(), t.getCreateTime());
        }
    }

    /** 页面级抓取明细（爬虫控制台的"逐页账单"） */
    public record CrawlPageView(Long id, String url, Integer depth, Integer httpStatus, String contentType,
                                String title, Integer charCount, String result, String resultText, String reason,
                                String filePath, Long fileSize, Integer durationMs, LocalDateTime createTime) {

        public static CrawlPageView of(CrawlPage p) {
            return new CrawlPageView(p.getId(), p.getUrl(), p.getDepth(), p.getHttpStatus(), p.getContentType(),
                    p.getTitle(), p.getCharCount(), p.getResult(), pageResultText(p.getResult()), p.getReason(),
                    p.getFilePath(), p.getFileSize(), p.getDurationMs(), p.getCreateTime());
        }
    }

    public record CrawlResourceView(Long id, Long taskId, String title, String sourceUrl, String fileType,
                                    String contentText, Integer contentLength, String status, String statusText,
                                    String reviewRemark, LocalDateTime reviewTime, Long docId,
                                    Integer aiScore, String aiComment, LocalDateTime createTime) {

        public static CrawlResourceView of(CrawlResource r) {
            return new CrawlResourceView(r.getId(), r.getTaskId(), r.getTitle(), r.getSourceUrl(), r.getFileType(),
                    r.getContentText(), r.getContentLength(), r.getStatus(), resourceStatusText(r.getStatus()),
                    r.getReviewRemark(), r.getReviewTime(), r.getDocId(),
                    r.getAiScore(), r.getAiComment(), r.getCreateTime());
        }
    }

    /* ----------------------------- 会话 / 问答 ----------------------------- */

    public record SessionView(Long id, Long userId, String username, String title, Integer messageCount,
                              LocalDateTime lastTime, LocalDateTime createTime) {
    }

    public record SourceView(Integer rankNo, Long chunkId, Long docId, String docTitle, String docNo,
                            String snippet, BigDecimal score, String url) {
    }

    public record MessageView(Long id, String role, String content, String model, Long latencyMs,
                              LocalDateTime createTime, List<SourceView> sources, List<String> suggestions,
                              boolean noHit) {
    }

    /**
     * 回答聚合视图。V2.7 追加 {@code skillCard}：问答链路自动识别「这个问题适合用哪个内置技能」，
     * 但不把长报告塞进聊天流，只给一张可一键跳转技能广场的卡片。
     */
    public record AnswerView(Long sessionId, Long messageId, String answer, String model, Long latencyMs,
                             List<SourceView> sources, List<String> suggestions, boolean noHit,
                             boolean cached, SkillCard skillCard, List<ProductCard> products) {
        /** V2.8 之前的老签名，保留给历史调用方与单测 */
        public AnswerView(Long sessionId, Long messageId, String answer, String model, Long latencyMs,
                          List<SourceView> sources, List<String> suggestions, boolean noHit,
                          boolean cached, SkillCard skillCard) {
            this(sessionId, messageId, answer, model, latencyMs, sources, suggestions, noHit,
                    cached, skillCard, List.of());
        }

        public AnswerView(Long sessionId, Long messageId, String answer, String model, Long latencyMs,
                          List<SourceView> sources, List<String> suggestions, boolean noHit, boolean cached) {
            this(sessionId, messageId, answer, model, latencyMs, sources, suggestions, noHit, cached, null);
        }

        public AnswerView(Long sessionId, Long messageId, String answer, String model, Long latencyMs,
                          List<SourceView> sources, List<String> suggestions, boolean noHit) {
            this(sessionId, messageId, answer, model, latencyMs, sources, suggestions, noHit, false, null);
        }
    }

    /* ----------------------------- 个人收藏 ----------------------------- */

    /** 收藏夹（含条目数，前端左侧分组直接用） */
    public record FolderView(Long id, String name, Integer isDefault, Integer sortNo, long count) {
    }

    /**
     * 收藏条目。
     *
     * <p>{@code available} 表示原对象是否还在：会话整段删除后收藏仍能看快照，
     * 但"查看原对话"按钮要置灰，避免点了跳到 404。</p>
     */
    public record FavoriteView(Long id, Long folderId, String folderName, String targetType, String targetTypeText,
                               Long targetId, Long sessionId, Long messageId, String title, String excerpt,
                               List<Map<String, Object>> sources, String note, String tags,
                               boolean available, LocalDateTime createTime) {
    }

    /* ----------------------------- 问答大厅 ----------------------------- */

    public record HallPostView(Long id, Long sessionId, Long messageId, Long userId, String authorName,
                               boolean anonymous, boolean mine, String question, String answer,
                               List<Map<String, Object>> sources, String category, String tags,
                               Integer likeCount, Integer viewCount, Integer favCount, String status,
                               String statusText, boolean featured, boolean liked, boolean faved,
                               LocalDateTime createTime) {
    }

    /* ----------------------------- 系统配置 ----------------------------- */

    public record StorageConfigView(String rootPath, String defaultRootPath, String source) {
    }

    /* ----------------------------- 统计 ----------------------------- */

    public record StatsView(long docTotal, long docIndexed, long docPending, long chunkTotal, long userTotal,
                            long answerTotal, long pendingResource, double avgLatency,
                            List<Map<String, Object>> dailyAnswers) {
    }

    /* ----------------------------- 字典转换 ----------------------------- */

    public static String docStatusText(String status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case "PENDING_REVIEW" -> "待审核";
            case "PARSING" -> "解析中";
            case "PARSED" -> "已切片待入库";
            case "INDEXED" -> "已入库";
            case "DISCARDED" -> "已废弃";
            case "REJECTED" -> "审核驳回";
            default -> status;
        };
    }

    public static String taskStatusText(String status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case "CREATED" -> "待运行";
            case "RUNNING" -> "运行中";
            case "FINISHED" -> "已完成";
            case "STOPPED" -> "已停止";
            case "FAILED" -> "失败";
            default -> status;
        };
    }

    public static String resourceStatusText(String status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case "PENDING" -> "待审核";
            case "APPROVED" -> "审核通过";
            case "REJECTED" -> "已驳回";
            case "IMPORTED" -> "已生成文档";
            default -> status;
        };
    }

    /** 爬虫逐页结果的"人话"文案：管理端不需要知道枚举值 */
    public static String pageResultText(String result) {
        if (result == null) {
            return "";
        }
        return switch (result) {
            case "SAVED" -> "已入池";
            case "DUPLICATE" -> "内容重复";
            case "TOO_SHORT" -> "正文过短";
            case "ROBOTS_DENY" -> "robots 禁止";
            case "HTTP_ERROR" -> "请求失败";
            case "PARSE_ERROR" -> "解析失败";
            case "SKIPPED" -> "已跳过";
            default -> result;
        };
    }

    /** 收藏类型文案 */
    public static String favoriteTypeText(String type) {
        if (type == null) {
            return "";
        }
        return switch (type) {
            case "MESSAGE" -> "单条回答";
            case "SESSION" -> "整段会话";
            case "CHUNK" -> "规范条文";
            case "HALL" -> "大厅问答";
            default -> type;
        };
    }

    /** 大厅状态文案 */
    public static String hallStatusText(String status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case "PENDING" -> "审核中";
            case "PUBLISHED" -> "已公开";
            case "HIDDEN" -> "已下架";
            case "REJECTED" -> "未通过";
            default -> status;
        };
    }

    /** 系统迭代日志条目 */
    public record ChangeLogView(Long id, String version, String title, String content,
                                String createdBy, LocalDateTime createTime, LocalDateTime updateTime) {
    }

    /* ----------------------------- V2.5：我的房屋 ----------------------------- */

    public record HouseView(Long id, String houseType, String houseTypeText, String location,
                            java.math.BigDecimal area, String layout, String floorInfo,
                            java.math.BigDecimal budgetWan, String notes, Integer isDefault,
                            LocalDateTime createTime, LocalDateTime updateTime) {

        public static HouseView of(com.hrrag.entity.UserHouse h) {
            return new HouseView(h.getId(), h.getHouseType(),
                    "BUILT".equals(h.getHouseType()) ? "已建成房屋" : "期望房屋",
                    h.getLocation(), h.getArea(), h.getLayout(), h.getFloorInfo(),
                    h.getBudgetWan(), h.getNotes(), h.getIsDefault(),
                    h.getCreateTime(), h.getUpdateTime());
        }
    }

    /** 房屋个性化装修建议（落库保存，回看直接用 id 取） */
    public record HouseAdviceView(Long id, Long houseId, String houseProfile, String question, String answer,
                                  String model, List<SourceView> sources, Long latencyMs,
                                  LocalDateTime createTime) {
    }

    /** 历史建议列表项：只给摘要，正文点开再看（避免列表接口拖回几十份全文） */
    public record HouseAdviceBrief(Long id, Long houseId, String houseProfile, String model,
                                   Long latencyMs, Integer answerLength, String preview,
                                   LocalDateTime createTime) {
    }

    public static String roleName(String code) {
        if (code == null) {
            return "";
        }
        return switch (code) {
            case "OWNER" -> "业主用户";
            case "KB_ADMIN" -> "知识库管理员";
            case "SUPER_ADMIN" -> "超级管理员";
            case "MERCHANT" -> "商家用户";
            default -> code;
        };
    }

    /* ----------------------------- V2.7：内置技能 ----------------------------- */

    /** 技能参数定义，前端据此动态渲染表单 */
    public record SkillParamView(String key, String label, String type, boolean required,
                                 List<String> options, String placeholder, String unit, String ask) {
    }

    /** 技能目录条目 */
    public record SkillView(String code, String name, String description, String icon, String category,
                            List<SkillParamView> params, List<String> examples, boolean estimate) {
        public static SkillView of(com.hrrag.rag.skill.SkillDefinition d) {
            return new SkillView(d.code(), d.name(), d.description(), d.icon(), d.category(),
                    d.params().stream().map(p -> new SkillParamView(p.key(), p.label(), p.type(),
                            p.required(), p.options(), p.placeholder(), p.unit(), p.ask())).toList(),
                    d.examples(), d.estimate());
        }
    }

    /** 意图识别结果（只探测、不执行） */
    public record SkillDetectionView(String code, String name, double confidence,
                                     List<String> matched, String reason) {
    }

    /** 问答回答下方的「已识别技能」卡片：点开即带问题跳到技能广场自动执行 */
    public record SkillCard(String code, String name, String reason, double confidence, String question) {
    }

    /** 「我的报告」列表项 */
    public record SkillRunBrief(Long id, String skillCode, String skillName, String status, String title,
                                String model, Long latencyMs, boolean estimate, LocalDateTime createTime) {
    }

    /**
     * 技能执行结果。
     *
     * <p>{@code status}：DONE 已出报告 / NEED_PARAMS 参数未齐（questions 为逐项追问）/
     * NO_HIT 未检索到依据（不生成假报告）。</p>
     */
    public record SkillRunResult(Long runId, String status, String skillCode, String skillName,
                                 String message, List<String> missingParams, List<String> questions,
                                 Map<String, Object> collected, SkillReport report) {
    }

    /* ----------------------------- V2.8：商家 / 商城 ----------------------------- */

    /** 商家主体视图；statusText 直接给中文，前端不必再维护枚举映射 */
    public record MerchantView(Long id, String name, String creditCode, String category,
                               String contactName, String contactPhone, String contactEmail,
                               String intro, String qualificationUrl, String status,
                               String statusText, String auditReason, Long boundUserId,
                               LocalDateTime createTime, Long productCount) {
        public static MerchantView of(com.hrrag.entity.Merchant m, Long productCount) {
            String text = switch (m.getStatus() == null ? "" : m.getStatus()) {
                case "APPROVED" -> "已通过";
                case "REJECTED" -> "已驳回";
                case "DISABLED" -> "已停用";
                default -> "待审核";
            };
            return new MerchantView(m.getId(), m.getName(), m.getCreditCode(), m.getCategory(),
                    m.getContactName(), m.getContactPhone(), m.getContactEmail(), m.getIntro(),
                    m.getQualificationUrl(), m.getStatus(), text, m.getAuditReason(),
                    m.getBoundUserId(), m.getCreateTime(), productCount);
        }
    }

    /** 入驻审核留痕 */
    public record MerchantAuditLogView(Long id, Long merchantId, String action, String fromStatus,
                                       String toStatus, Long operatorId, String reason,
                                       LocalDateTime createTime) {
        public static MerchantAuditLogView of(com.hrrag.entity.MerchantAuditLog l) {
            return new MerchantAuditLogView(l.getId(), l.getMerchantId(), l.getAction(),
                    l.getFromStatus(), l.getToStatus(), l.getOperatorId(), l.getReason(), l.getCreateTime());
        }
    }

    public record MerchantApplyResult(Long id, String status, String message) {
    }

    /** 商品标签 */
    public record ProductTagView(String tagType, String tagValue) {
    }

    /** 商家端 / 管理端商品视图（含审核态） */
    public record ProductView(Long id, Long merchantId, String merchantName, String title,
                              String category, String spec, java.math.BigDecimal priceMin,
                              java.math.BigDecimal priceMax, String detailUrl, String imageUrl,
                              String description, String auditStatus, String saleStatus,
                              String auditReason, List<ProductTagView> tags,
                              LocalDateTime createTime, LocalDateTime updateTime) {
    }

    /**
     * 业主端商品卡片。
     *
     * <p>明确是商家提供信息、不是国标依据；matchScore 为场景匹配度具体数值（0~1），
     * 前端必须显示数字，不允许用 "-" 占位。</p>
     */
    public record ProductCard(Long id, Long merchantId, String merchantName, String title,
                              String category, String spec, java.math.BigDecimal priceMin,
                              java.math.BigDecimal priceMax, String detailUrl, String imageUrl,
                              String description, List<ProductTagView> tags,
                              double matchScore, String reason) {
    }

    /** 商城分页结果 */
    public record MallPage(List<ProductCard> records, long total, long page, long size) {
    }

    /** 商城五维筛选枚举 */
    public record MallFilters(List<String> scenes, List<String> categories, List<String> budgets,
                              List<String> layouts, List<String> styles) {
    }

    /** 看板指标项 */
    public record Metric(String label, long value, String extra) {
    }

    public record TrendPoint(String date, long questionCount, long clickCount) {
    }

    /** 商家需求趋势看板；enough=false 时前端不得渲染误导性结论 */
    public record DashboardView(int days, long sampleSize, boolean enough,
                                List<Metric> topQuestions, List<Metric> topScenes,
                                List<Metric> topCategories, List<Metric> topBudgets,
                                List<Metric> topLayouts, List<Metric> productClicks,
                                List<TrendPoint> trend, String notice) {
    }

    public record InsightView(String question, String answer, String model, Long latencyMs,
                              String metricsJson, LocalDateTime createTime) {
    }

    public record InsightBrief(Long id, String question, String model, Long latencyMs,
                               LocalDateTime createTime) {
    }

    /* ----------------------------- V2.9：双区域商城 / 站内详情 / 私聊 ----------------------------- */

    /**
     * 平台商品区卡片。
     *
     * <p>{@code detailUrl} 由服务端保证是对应平台的可达链接；{@code source} 区分内置目录（CATALOG）
     * 与联网搜索增强（NETWORK）。平台商品不走站内详情终点。</p>
     */
    public record PlatformProductView(Long id, String platform, String title, String category, String spec,
                                      BigDecimal priceMin, BigDecimal priceMax, String imageUrl,
                                      String detailUrl, String description, String source) {
    }

    /** 商家卡片（入驻商家商品区顶部展示，提供发起会话入口） */
    public record MerchantCardView(Long id, String name, String category, String intro,
                                   String contactName, String status, long productCount) {
    }

    /**
     * 入驻商家商品区卡片。
     *
     * <p>{@code detailMode=EXTERNAL} 表示有商家自指定的跳转 URL，点「查看详情」外跳；
     * {@code INTERNAL} 表示未配置 URL，统一进入站内商品详情终点。</p>
     */
    public record MerchantProductCard(Long id, Long merchantId, String merchantName, String title,
                                      String category, String spec, BigDecimal priceMin, BigDecimal priceMax,
                                      String detailUrl, String imageUrl, String description,
                                      List<ProductTagView> tags, String auditStatus, String saleStatus,
                                      String detailMode, LocalDateTime updateTime) {
    }

    public record MerchantMallPage(List<MerchantProductCard> records, long total, long page, long size) {
    }

    /** 站内商品详情终点：未配置外部 URL 时的统一承接页数据 */
    public record ProductDetailView(Long id, Long merchantId, String merchantName, String merchantIntro,
                                    String title, String category, String spec, BigDecimal priceMin,
                                    BigDecimal priceMax, String imageUrl, String description,
                                    List<ProductTagView> tags, String auditStatus, String saleStatus,
                                    String detailUrl, String detailMode, LocalDateTime updateTime) {
    }

    /** 私聊会话；selfRole/peerName 由服务端按当前登录身份计算，前端不猜角色 */
    public record DmConversationView(Long id, Long ownerId, Long merchantId, String peerName,
                                     String selfRole, String title, String lastMessage,
                                     LocalDateTime lastMessageAt, int unread, String status,
                                     LocalDateTime createTime) {
    }

    public record DmMessageView(Long id, Long conversationId, String senderRole, boolean mine,
                                String content, LocalDateTime createTime) {
    }
}
