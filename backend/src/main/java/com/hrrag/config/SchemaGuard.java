package com.hrrag.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;

/**
 * 启动时的表结构守卫。
 *
 * <p><b>解决什么问题：</b>V2 的功能（收藏 / 大厅 / 爬虫控制台 / 存储配置）引入了新表，
 * 如果换一台机器部署时忘记执行 {@code sql/migration_v2.sql}，这些接口会整块 500，
 * 而且报错信息对非数据库背景的使用者毫无指引。这里在启动时跑一遍<b>幂等</b>建表脚本
 * （{@code CREATE TABLE IF NOT EXISTS}），保证"代码起来了，功能就是可用的"。</p>
 *
 * <p><b>边界：</b>只建表、只插入一条默认配置，<b>不做任何删除或修改</b>；
 * 执行失败只记 warn 不阻断启动 —— 建表是便利措施，不该成为服务起不来的理由。
 * 加字段（{@code ALTER TABLE}）不在本类职责内，因为 MySQL 8 没有
 * {@code ADD COLUMN IF NOT EXISTS}，重复执行会失败，那部分仍由迁移脚本一次性完成。</p>
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)   // 必须早于 DataInitializer：演示商家账号依赖这里补的 MERCHANT 角色
@RequiredArgsConstructor
public class SchemaGuard implements ApplicationRunner {

    private final DataSource dataSource;

    @Override
    public void run(ApplicationArguments args) {
        try (Connection connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection,
                    new EncodedResource(new ClassPathResource("db/ensure-v2.sql"), StandardCharsets.UTF_8));
            // V2.5 增量列：MySQL 8 没有 ADD COLUMN IF NOT EXISTS，放脚本里重复启动会失败，
            // 这里先查 INFORMATION_SCHEMA 再决定是否执行，幂等且无副作用
            ensureColumn(connection, "crawl_task", "task_type",
                    "VARCHAR(20) NOT NULL DEFAULT 'MANUAL' COMMENT '任务类型：MANUAL 手动 / SMART 智能爬虫'");
            ensureColumn(connection, "crawl_resource", "ai_score",
                    "INT NULL COMMENT 'AI 相关度评分 0-10（智能爬虫写入）'");
            ensureColumn(connection, "crawl_resource", "ai_comment",
                    "VARCHAR(500) NULL COMMENT 'AI 相关性判断说明'");
            ensureColumn(connection, "chat_message_source", "source_url",
                    "VARCHAR(1000) NULL COMMENT '网页来源链接（联网热点模式，国标模式为空）'");
            // V2.6：文档入库状态一致性（错误时间 / 最近成功时间）+ 账号体系
            ensureColumn(connection, "kb_document", "error_at",
                    "DATETIME NULL COMMENT '最近一次解析/入库失败时间'");
            ensureColumn(connection, "kb_document", "last_success_at",
                    "DATETIME NULL COMMENT '最近一次解析/入库成功时间（异步任务完成凭据）'");
            ensureColumn(connection, "sys_user", "pwd_version",
                    "INT NOT NULL DEFAULT 0 COMMENT '密码版本，改密/找回密码后 +1，使旧 JWT 失效'");
            // 邮箱/手机号全局唯一：注册、自助改绑、找回密码都依赖它
            ensureIndex(connection, "sys_user", "uk_phone", "(`phone`)");
            ensureIndex(connection, "sys_user", "uk_email", "(`email`)");
            // V2.8：商家账号绑定商家主体；服务端所有商家接口强制按此列隔离数据
            ensureColumn(connection, "sys_user", "merchant_id",
                    "BIGINT NULL COMMENT '所属商家 ID（MERCHANT 角色必填，服务端按此隔离数据）'");
            log.info("V2 表结构校验完成（收藏 / 大厅 / 爬虫明细 / 系统配置 / 状态一致性 / 账号体系 / 商家商城）");
            logSeedStats(connection);
        } catch (Exception e) {
            log.warn("V2 表结构自动补齐失败，请手工执行 sql/migration_v2.sql：{}", e.getMessage());
        }
    }

    /**
     * V2.9.2 只读自检：把「看板演示数据」和「本地商品主图」的落库结果写进启动日志。
     * 只读、不修改任何数据，且复用应用自身连接（无需外部数据库凭据）；
     * 演示环境看板图表空白时，看这一行即可判断是数据没灌进来还是前端渲染问题。
     */
    private void logSeedStats(Connection connection) {
        try (var st = connection.createStatement()) {
            StringBuilder dims = new StringBuilder();
            try (var rs = st.executeQuery(
                    "SELECT dimension, COUNT(*), COALESCE(SUM(question_count), 0) "
                            + "FROM demand_signal WHERE signal_date >= CURDATE() - INTERVAL 6 DAY "
                            + "GROUP BY dimension ORDER BY dimension")) {
                while (rs.next()) {
                    dims.append(rs.getString(1)).append('=').append(rs.getLong(2))
                            .append("组/").append(rs.getLong(3)).append("问 ");
                }
            }
            long clicks = scalar(st, "SELECT COUNT(*) FROM product_click "
                    + "WHERE create_time >= CURDATE() - INTERVAL 6 DAY");
            long localImages = scalar(st, "SELECT "
                    + "(SELECT COUNT(*) FROM product WHERE image_url LIKE '/products/%') + "
                    + "(SELECT COUNT(*) FROM platform_product WHERE image_url LIKE '/products/%')");
            log.info("V2.9.2 自检 | 近7日看板维度：{}| 近7日商品点击：{} 条 | 本地主图：{} 件",
                    dims.toString().trim(), clicks, localImages);
        } catch (Exception e) {
            log.warn("V2.9.2 自检失败（只读检查，不影响启动）：{}", e.getMessage());
        }
    }

    private static long scalar(java.sql.Statement st, String sql) throws java.sql.SQLException {
        try (var rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0L;
        }
    }

    /** 缺列才补，已有列不动作（幂等）。失败只 warn，不阻断启动。 */
    private void ensureColumn(Connection connection, String table, String column, String definition) {
        try {
            var ps = connection.prepareStatement(
                    "SELECT COUNT(*) FROM information_schema.COLUMNS "
                            + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = ?");
            ps.setString(1, table);
            ps.setString(2, column);
            var rs = ps.executeQuery();
            rs.next();
            if (rs.getInt(1) == 0) {
                try (var alter = connection.createStatement()) {
                    alter.executeUpdate("ALTER TABLE `" + table + "` ADD COLUMN `" + column + "` " + definition);
                    log.info("表 {} 补列 {} 成功", table, column);
                }
            }
        } catch (Exception e) {
            log.warn("表 {} 补列 {} 失败（若功能异常请手工执行迁移 SQL）: {}", table, column, e.getMessage());
        }
    }

    /** 缺索引才建，已有索引不动作（幂等）。失败只 warn，不阻断启动。 */
    private void ensureIndex(Connection connection, String table, String indexName, String columns) {
        try {
            var ps = connection.prepareStatement(
                    "SELECT COUNT(*) FROM information_schema.STATISTICS "
                            + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND INDEX_NAME = ?");
            ps.setString(1, table);
            ps.setString(2, indexName);
            var rs = ps.executeQuery();
            rs.next();
            if (rs.getInt(1) == 0) {
                try (var alter = connection.createStatement()) {
                    alter.executeUpdate("ALTER TABLE `" + table + "` ADD UNIQUE KEY `" + indexName + "` " + columns);
                    log.info("表 {} 补唯一索引 {} 成功", table, indexName);
                }
            }
        } catch (Exception e) {
            log.warn("表 {} 补索引 {} 失败（可能存在重复值，请人工核对）: {}", table, indexName, e.getMessage());
        }
    }
}
