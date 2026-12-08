package com.hrrag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hrrag.entity.MerchantAuditLog;

/** 商家审核留痕（V2.8）的通用 Mapper；复杂聚合单独放 MerchantStatsMapper。 */
public interface MerchantAuditLogMapper extends BaseMapper<MerchantAuditLog> {
}
