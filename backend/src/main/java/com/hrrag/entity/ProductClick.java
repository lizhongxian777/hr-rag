package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 商品点击埋点（V2.8 / U-01、U-02、M-04、M-08）。
 *
 * <p>user_id 只用于「去重业主数」聚合计数，任何商家端接口都不会把它或业主身份返回出去。</p>
 */
@Data
@TableName("product_click")
public class ProductClick {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long productId;

    private Long merchantId;

    private Long userId;

    private Long messageId;

    /** CHAT（回答下方卡片） / MALL（商城页） */
    private String source;

    private String scene;

    private Integer position;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
