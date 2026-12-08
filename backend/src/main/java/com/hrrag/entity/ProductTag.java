package com.hrrag.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 商品五维场景标签（V2.8 / U-01、U-02）。
 *
 * <p>tagType 固定为 SCENE / STYLE / BUDGET / LAYOUT / MATERIAL，
 * 商城多维筛选与问答下方商品匹配都以这张表为准。</p>
 */
@Data
@TableName("product_tag")
public class ProductTag {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long productId;

    private String tagType;

    private String tagValue;
}
