package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 收藏夹（favorite_folder）。
 *
 * <p>每个用户注册后自动创建一个"我的收藏"默认夹（{@code isDefault=1}），不可删除；
 * 其余为用户自定义分组，用于按装修阶段（水电/防水/验收）归类。</p>
 */
@Data
@TableName("favorite_folder")
public class FavoriteFolder {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private String name;

    private Integer sortNo;

    /** 1=默认收藏夹（不可删除） */
    private Integer isDefault;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
