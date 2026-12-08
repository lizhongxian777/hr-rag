package com.hrrag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hrrag.entity.DemandSignal;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 业主需求脱敏日聚合（V2.8）的读写 Mapper。
 *
 * <p>只存「日期 + 维度 + 脱敏分组值 + 计数」，<b>不存任何提问原文、用户 ID 或商品详情</b>；
 * 商家看板因此不可能反查到具体业主。写入用 {@code ON DUPLICATE KEY UPDATE} 依赖
 * {@code uk_signal(signal_date, dimension, dim_value)} 唯一键，重复提问只累加计数。</p>
 */
public interface DemandSignalMapper extends BaseMapper<DemandSignal> {

    /** 累加一条脱敏信号；q/c 为本次要加的问题数 / 点击数 */
    @Insert("""
            INSERT INTO demand_signal (signal_date, dimension, dim_value, question_count, click_count, user_count)
            VALUES (#{d}, #{dim}, #{val}, #{q}, #{c}, 1)
            ON DUPLICATE KEY UPDATE
              question_count = question_count + VALUES(question_count),
              click_count = click_count + VALUES(click_count),
              user_count = user_count + 1
            """)
    int bump(@Param("d") LocalDate d, @Param("dim") String dim, @Param("val") String val,
             @Param("q") int q, @Param("c") int c);

    /** 某维度 Top N，返回 label / value 两列 */
    @Select("""
            SELECT dim_value AS label, SUM(question_count) AS value
            FROM demand_signal
            WHERE signal_date >= #{from} AND dimension = #{dim}
            GROUP BY dim_value
            ORDER BY value DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> top(@Param("dim") String dimension, @Param("from") LocalDate from,
                                  @Param("limit") int limit);

    /** 窗口内的总提问数，用于小样本保护 */
    @Select("""
            SELECT COALESCE(SUM(question_count), 0)
            FROM demand_signal
            WHERE signal_date >= #{from} AND dimension = 'QUESTION'
            """)
    long sampleSize(@Param("from") LocalDate from);

    /** 按日趋势：问题量只取 QUESTION 维度，避免各维度重复计数 */
    @Select("""
            SELECT DATE_FORMAT(signal_date, '%Y-%m-%d') AS day,
                   SUM(CASE WHEN dimension = 'QUESTION' THEN question_count ELSE 0 END) AS questions,
                   SUM(click_count) AS clicks
            FROM demand_signal
            WHERE signal_date >= #{from}
            GROUP BY signal_date
            ORDER BY signal_date
            """)
    List<Map<String, Object>> trend(@Param("from") LocalDate from);
}
