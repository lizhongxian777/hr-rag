package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 平台商品目录（V2.9 · 业主端「平台商品区」）。
 *
 * <p>与商家自营的 {@code product} 表完全分离：本表只描述主流购物平台上的商品，
 * 每条记录必定能生成对应平台的商品页 URL，因此「查看详情」一律外跳，
 * 绝不进入站内商品详情终点。</p>
 */
@Data
@TableName("platform_product")
public class PlatformProduct {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 淘宝 / 天猫 / 京东 / 拼多多 / 苏宁 */
    private String platform;

    private String title;

    private String category;

    private String spec;

    private BigDecimal priceMin;

    private BigDecimal priceMax;

    private String imageUrl;

    /** 平台商品详情页；为空时由服务端按 platform + searchKey 生成平台站内商品页 */
    private String detailUrl;

    private String searchKey;

    private String description;

    private String keywords;

    private String status;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
