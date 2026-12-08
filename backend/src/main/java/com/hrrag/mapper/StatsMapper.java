package com.hrrag.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 统计查询 Mapper（看板与测试数据采集用）。
 */
@Mapper
public interface StatsMapper {

    @Select("SELECT COUNT(*) FROM kb_document WHERE status = #{status}")
    long countDocumentByStatus(@Param("status") String status);

    @Select("SELECT COUNT(*) FROM kb_chunk")
    long countChunk();

    @Select("SELECT COUNT(*) FROM sys_user WHERE deleted = 0")
    long countUser();

    @Select("SELECT COUNT(*) FROM chat_message WHERE role = 'assistant'")
    long countAnswer();

    @Select("SELECT COUNT(*) FROM crawl_resource WHERE status = 'PENDING'")
    long countPendingResource();

    /** 最近 7 天每日问答量，用于折线图 */
    @Select("""
            SELECT DATE(create_time) AS day, COUNT(*) AS total
            FROM chat_message
            WHERE role = 'assistant'
              AND create_time >= DATE_SUB(CURDATE(), INTERVAL 6 DAY)
            GROUP BY DATE(create_time)
            ORDER BY day
            """)
    List<Map<String, Object>> selectDailyAnswers();

    /** 平均回答耗时（毫秒），论文性能章节可直接引用 */
    @Select("SELECT IFNULL(AVG(latency_ms), 0) FROM chat_message WHERE role = 'assistant' AND latency_ms > 0")
    double avgLatency();

    /* ------------------------- 检索质量（V2 埋点） ------------------------- */

    /**
     * 零命中回答数：检索不到依据时系统不调用大模型，直接给固定话术。
     * 这个指标是"防幻觉"是否真的生效的直接证据，也是知识库覆盖度的反向指标。
     */
    @Select("SELECT COUNT(*) FROM chat_message WHERE role = 'assistant' AND no_hit = 1")
    long countNoHit();

    /** 平均单次回答引用条数，衡量检索给出的依据是否充分 */
    @Select("""
            SELECT IFNULL(AVG(cnt), 0) FROM (
                SELECT m.id, COUNT(s.id) AS cnt
                FROM chat_message m
                LEFT JOIN chat_message_source s ON s.message_id = m.id
                WHERE m.role = 'assistant'
                GROUP BY m.id
            ) t
            """)
    double avgCitationCount();

    /** 规范热度榜：被引用最多的知识库文档（零人工维护，完全由真实问答聚合而来） */
    @Select("""
            SELECT s.doc_id          AS docId,
                   s.doc_title       AS docTitle,
                   s.doc_no          AS docNo,
                   COUNT(*)          AS citations,
                   COUNT(DISTINCT s.message_id) AS answerCount
            FROM chat_message_source s
            WHERE s.doc_id IS NOT NULL
            GROUP BY s.doc_id, s.doc_title, s.doc_no
            ORDER BY citations DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> selectTopCitedDocs(@Param("limit") int limit);

    /** 最近 N 条零命中问题，用于反推知识库还缺什么 */
    @Select("""
            SELECT m.id AS messageId, m.create_time AS createTime,
                   (SELECT q.content FROM chat_message q
                     WHERE q.session_id = m.session_id AND q.id < m.id AND q.role = 'user'
                     ORDER BY q.id DESC LIMIT 1) AS question
            FROM chat_message m
            WHERE m.role = 'assistant' AND m.no_hit = 1
            ORDER BY m.id DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> selectRecentNoHit(@Param("limit") int limit);
    /* ------------------------- 每日趋势（V2.4 看板图表） ------------------------- */

    /** 每日回答量 / 零命中数 / 平均耗时（近 N 天，看板折线图数据源） */
    @Select("""
            SELECT DATE(create_time) AS day,
                   COUNT(*) AS answers,
                   IFNULL(SUM(no_hit = 1), 0) AS noHit,
                   IFNULL(AVG(latency_ms), 0) AS avgLatency
            FROM chat_message
            WHERE role = 'assistant'
              AND create_time >= DATE_SUB(CURDATE(), INTERVAL #{days} DAY)
            GROUP BY DATE(create_time)
            ORDER BY day
            """)
    List<Map<String, Object>> selectDailyTrend(@Param("days") int days);

    /** 每日平均引用数（衡量检索质量趋势：突然下降通常意味着语料或阈值变动） */
    @Select("""
            SELECT DATE(t.create_time) AS day, IFNULL(AVG(t.cnt), 0) AS avgSources
            FROM (SELECT m.id, m.create_time, COUNT(s.id) AS cnt
                    FROM chat_message m
                    LEFT JOIN chat_message_source s ON s.message_id = m.id
                   WHERE m.role = 'assistant'
                     AND m.create_time >= DATE_SUB(CURDATE(), INTERVAL #{days} DAY)
                   GROUP BY m.id, m.create_time) t
            GROUP BY DATE(t.create_time)
            ORDER BY day
            """)
    List<Map<String, Object>> selectDailySources(@Param("days") int days);
}
