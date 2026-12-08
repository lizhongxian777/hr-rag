package com.hrrag.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 商家看板专用聚合查询（V2.8）。
 *
 * <p>刻意不继承 BaseMapper：这里没有单表 CRUD，全部是只读聚合。
 * 商品点击只统计当前商家自己的商品，避免 A 商家看到 B 商家的经营数据。</p>
 */
public interface MerchantStatsMapper {

    @Select("""
            SELECT p.title AS label, COUNT(*) AS value,
                   DATE_FORMAT(MAX(c.create_time), '%Y-%m-%d %H:%i') AS extra
            FROM product_click c
            JOIN product p ON p.id = c.product_id
            WHERE c.merchant_id = #{merchantId} AND c.create_time >= #{from}
            GROUP BY c.product_id, p.title
            ORDER BY value DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> productClicks(@Param("merchantId") Long merchantId,
                                            @Param("from") LocalDateTime from,
                                            @Param("limit") int limit);
}
