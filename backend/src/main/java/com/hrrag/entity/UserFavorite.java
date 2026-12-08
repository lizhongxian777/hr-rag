package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户收藏（user_favorite）。
 *
 * <p><b>为什么是"半快照"：</b>只存目标 ID 时，原会话一旦删除收藏就成死链；
 * 只存正文副本时，原回答更新后收藏内容会过期。因此这里同时保存
 * {@code title / excerpt / sourcesJson} 快照用于兜底展示，
 * 以及 {@code sessionId / messageId} 用于"回跳原对话"。展示时优先用快照，
 * 回跳前再校验原消息是否仍存在。</p>
 */
@Data
@TableName("user_favorite")
public class UserFavorite {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 所属收藏夹，空=未分类 */
    private Long folderId;

    /** MESSAGE=单条回答 / SESSION=整段会话 / CHUNK=规范条文 / HALL=大厅问答 */
    private String targetType;

    private Long targetId;

    /** 冗余字段：原会话，便于回跳 */
    private Long sessionId;

    /** 冗余字段：原消息，便于定位到具体回答 */
    private Long messageId;

    /** 快照：标题（问题或条文名） */
    private String title;

    /** 快照：正文摘要（回答或条文原文，最多 2000 字） */
    private String excerpt;

    /** 快照：引用来源列表（JSON 字符串） */
    private String sourcesJson;

    private String note;

    /** 标签，逗号分隔 */
    private String tags;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
