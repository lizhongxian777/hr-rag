package com.hrrag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hrrag.entity.KbChunk;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 切片 Mapper。
 */
public interface KbChunkMapper extends BaseMapper<KbChunk> {

    /**
     * 取出所有"可检索"切片：文档已解析（PARSED）或已向量化（INDEXED）且切片启用。
     *
     * <p>该查询同时为 BM25 内存索引提供数据源。</p>
     *
     * <p><b>为什么不只取 INDEXED：</b>BM25 是纯内存关键词检索，不依赖 Qdrant 与向量模型。
     * 若限定 INDEXED（= 向量化成功），一旦向量库或 BGE 服务不可用，
     * 关键词通道会跟着一起失效，整个问答直接归零——而这恰恰是最需要关键词兜底的时刻。
     * 因此解析完成（PARSED）即视为可检索：向量通道失败时仍有可靠的关键词召回。</p>
     */
    @Select("""
            SELECT c.id, c.doc_id, c.chunk_index, c.content, c.char_count, c.enabled,
                   d.title AS doc_title, d.doc_no AS doc_no
            FROM kb_chunk c
                     JOIN kb_document d ON d.id = c.doc_id
            WHERE d.status IN ('PARSED', 'INDEXED')
              AND c.enabled = 1
            """)
    List<KbChunk> selectSearchable();

    /** 文档下的切片（含标题，便于管理端展示） */
    @Select("""
            SELECT c.*, d.title AS doc_title, d.doc_no AS doc_no
            FROM kb_chunk c
                     JOIN kb_document d ON d.id = c.doc_id
            WHERE c.doc_id = #{docId}
            ORDER BY c.chunk_index
            """)
    List<KbChunk> selectByDocId(@Param("docId") Long docId);
}
