package com.hrrag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hrrag.entity.ProductClick;

/** 商品点击埋点（V2.8）的通用 Mapper；复杂聚合单独放 MerchantStatsMapper。 */
public interface ProductClickMapper extends BaseMapper<ProductClick> {
}
