package com.hrrag.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.hrrag.entity.KbChunk;
import com.hrrag.entity.KbDocument;
import com.hrrag.mapper.KbChunkMapper;
import com.hrrag.mapper.KbDocumentMapper;
import com.hrrag.mapper.StatsMapper;
import com.hrrag.vo.Views;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 运营看板统计服务。
 */
@Service
@RequiredArgsConstructor
public class StatsService {

    private final StatsMapper statsMapper;
    private final KbDocumentMapper documentMapper;
    private final KbChunkMapper chunkMapper;

    /** 首页/后台看板概览数据 */
    public Views.StatsView overview() {
        long docTotal = documentMapper.selectCount(null);
        long indexed = statsMapper.countDocumentByStatus("INDEXED");
        long pending = statsMapper.countDocumentByStatus("PENDING_REVIEW");
        long chunkTotal = chunkMapper.selectCount(null);
        long userTotal = statsMapper.countUser();
        long answerTotal = statsMapper.countAnswer();
        long pendingResource = statsMapper.countPendingResource();
        double avgLatency = Math.round(statsMapper.avgLatency() * 10) / 10.0;
        return new Views.StatsView(docTotal, indexed, pending, chunkTotal, userTotal, answerTotal,
                pendingResource, avgLatency, statsMapper.selectDailyAnswers());
    }

    /** 知识库健康度：切片启用率、向量化完成率 */
    public java.util.Map<String, Object> knowledgeHealth() {
        long total = chunkMapper.selectCount(null);
        long enabled = chunkMapper.selectCount(Wrappers.<KbChunk>lambdaQuery().eq(KbChunk::getEnabled, 1));
        long embedded = chunkMapper.selectCount(Wrappers.<KbChunk>lambdaQuery().eq(KbChunk::getEmbeddingStatus, 1));
        long docs = documentMapper.selectCount(Wrappers.<KbDocument>lambdaQuery().eq(KbDocument::getStatus, "INDEXED"));
        return java.util.Map.of(
                "chunkTotal", total,
                "enabledChunks", enabled,
                "embeddedChunks", embedded,
                "indexedDocs", docs,
                "enabledRate", total == 0 ? 0 : Math.round(enabled * 1000.0 / total) / 10.0,
                "embedRate", total == 0 ? 0 : Math.round(embedded * 1000.0 / total) / 10.0);
    }

    /**
     * 检索质量报告（论文"实验与分析"章节的数据来源）。
     *
     * <p>三个指标各自回答一个问题：零命中率反映知识库覆盖度是否够；
     * 平均引用条数反映检索给出的依据是否充分；零命中问题清单则直接指出"下一批该采什么规范"。</p>
     */
    public java.util.Map<String, Object> retrievalQuality() {
        long answers = statsMapper.countAnswer();
        long noHit = statsMapper.countNoHit();
        java.util.Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("answerTotal", answers);
        map.put("noHitTotal", noHit);
        map.put("noHitRate", answers == 0 ? 0 : Math.round(noHit * 1000.0 / answers) / 10.0);
        map.put("avgCitation", Math.round(statsMapper.avgCitationCount() * 10) / 10.0);
        map.put("topDocs", statsMapper.selectTopCitedDocs(10));
        map.put("recentNoHit", statsMapper.selectRecentNoHit(10));
        return map;
    }

    /**
     * 每日运营趋势（近 N 天）：回答量、零命中数、平均耗时、平均引用数。
     * 看板折线图数据源；avgSources 单独查（JOIN 聚合代价高，与主趋势分开）。
     */
    public java.util.Map<String, Object> dailyTrend(int days) {
        int d = Math.min(Math.max(days, 7), 90);
        var trend = statsMapper.selectDailyTrend(d);
        var sources = statsMapper.selectDailySources(d);
        java.util.Map<String, Object> srcByDay = new java.util.HashMap<>();
        for (var row : sources) {
            srcByDay.put(String.valueOf(row.get("day")), ((Number) row.get("avgSources")).doubleValue());
        }
        java.util.List<java.util.Map<String, Object>> points = new java.util.ArrayList<>();
        for (var row : trend) {
            String day = String.valueOf(row.get("day"));
            java.util.Map<String, Object> pt = new java.util.HashMap<>();
            pt.put("day", day);
            pt.put("answers", ((Number) row.get("answers")).intValue());
            pt.put("noHit", ((Number) row.get("noHit")).intValue());
            pt.put("avgLatencyMs", ((Number) row.get("avgLatency")).longValue());
            Object as = srcByDay.get(day);
            pt.put("avgSources", as == null ? 0 : ((Number) as).doubleValue());
            points.add(pt);
        }
        java.util.Map<String, Object> result = new java.util.HashMap<>();
        result.put("days", d);
        result.put("points", points);
        return result;
    }
}
