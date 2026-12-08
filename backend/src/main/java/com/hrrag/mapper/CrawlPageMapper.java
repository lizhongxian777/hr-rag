package com.hrrag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hrrag.entity.CrawlPage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 爬虫页面明细 Mapper。
 */
@Mapper
public interface CrawlPageMapper extends BaseMapper<CrawlPage> {

    /** 各结果类型计数，用于任务详情页顶部的"已存/重复/过短/失败"汇总条 */
    @Select("""
            SELECT result AS result, COUNT(*) AS total
            FROM crawl_page
            WHERE task_id = #{taskId}
            GROUP BY result
            """)
    List<Map<String, Object>> countByResult(@Param("taskId") Long taskId);

    /** 已成功保存的 URL 哈希集合，断点续爬时作为跳过集 */
    @Select("SELECT url_hash FROM crawl_page WHERE task_id = #{taskId} AND result = 'SAVED'")
    List<String> selectSavedHashes(@Param("taskId") Long taskId);

    /** 任务级去重判断：同一任务下同一 URL 只留一行（重试时更新而非新增） */
    @Select("SELECT * FROM crawl_page WHERE task_id = #{taskId} AND url_hash = #{urlHash} LIMIT 1")
    CrawlPage selectByTaskAndHash(@Param("taskId") Long taskId, @Param("urlHash") String urlHash);
}
