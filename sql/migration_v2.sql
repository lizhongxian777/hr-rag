-- =============================================================================
--  V2.0 增量迁移脚本：收藏 / 大厅 / 爬虫控制台 / 检索埋点
--  适用：已按 schema.sql 初始化过的库；全新部署请直接执行 schema.sql（已含本脚本内容）
--  执行：mysql -uroot -p --default-character-set=utf8mb4 < sql/migration_v2.sql
-- =============================================================================

USE `hr_rag`;

-- -----------------------------------------------------------------------------
-- 1. 检索埋点：每条回答记录召回明细与"是否零命中"，为管理端调试与质量分析提供数据源
-- -----------------------------------------------------------------------------
ALTER TABLE `chat_message`
    ADD COLUMN `recall_json` TEXT DEFAULT NULL COMMENT '召回明细快照（JSON：chunkId/来源/分数/阶段）' AFTER `suggestions`,
    ADD COLUMN `no_hit`      TINYINT NOT NULL DEFAULT 0 COMMENT '是否零命中（1=未检索到依据，未调用大模型）' AFTER `recall_json`;

-- -----------------------------------------------------------------------------
-- 2. 爬虫控制台：任务增加存储子目录、定时表达式、当前 URL、跳过数
-- -----------------------------------------------------------------------------
ALTER TABLE `crawl_task`
    ADD COLUMN `storage_dir`   VARCHAR(200)  DEFAULT NULL COMMENT '本任务文件子目录（相对 app.storage.root，空=按默认规则生成）' AFTER `category`,
    ADD COLUMN `cron_expr`     VARCHAR(60)   DEFAULT NULL COMMENT '定时表达式（预留，空=仅手动触发）' AFTER `storage_dir`,
    ADD COLUMN `current_url`   VARCHAR(1000) DEFAULT NULL COMMENT '当前正在抓取的 URL，供进度面板展示' AFTER `cron_expr`,
    ADD COLUMN `skipped_count` INT NOT NULL DEFAULT 0 COMMENT '跳过数（正文过短/内容重复/robots 禁止/文件类型不符）' AFTER `fail_count`;

-- -----------------------------------------------------------------------------
-- 3. 页面级抓取明细：回答"爬了哪些、为什么跳过、文件放在哪"
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `crawl_page`
(
    `id`           BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `task_id`      BIGINT        NOT NULL COMMENT '所属任务',
    `url`          VARCHAR(1000) NOT NULL COMMENT '页面地址',
    `url_hash`     CHAR(64)      NOT NULL COMMENT 'URL 的 SHA-256（长 URL 无法直接建唯一索引）',
    `depth`        INT           NOT NULL DEFAULT 0 COMMENT 'BFS 遍历深度',
    `http_status`  INT           DEFAULT NULL COMMENT 'HTTP 状态码',
    `content_type` VARCHAR(80)   DEFAULT NULL COMMENT '响应内容类型',
    `title`        VARCHAR(300)  DEFAULT NULL COMMENT '页面标题',
    `char_count`   INT           DEFAULT NULL COMMENT '抽取正文字符数',
    `result`       VARCHAR(20)   NOT NULL COMMENT 'SAVED/DUPLICATE/TOO_SHORT/ROBOTS_DENY/HTTP_ERROR/PARSE_ERROR',
    `reason`       VARCHAR(300)  DEFAULT NULL COMMENT '人可读的原因说明',
    `file_path`    VARCHAR(500)  DEFAULT NULL COMMENT '落地文件（相对 app.storage.root）',
    `file_size`    BIGINT        DEFAULT NULL COMMENT '文件字节数',
    `duration_ms`  INT           DEFAULT NULL COMMENT '单页耗时（毫秒）',
    `create_time`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_task_url` (`task_id`, `url_hash`),
    KEY `idx_task_result` (`task_id`, `result`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='爬虫页面级抓取明细';

-- -----------------------------------------------------------------------------
-- 4. 个人收藏：收藏夹 + 收藏条目（半快照，原会话删除后仍可读）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `favorite_folder`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`     BIGINT      NOT NULL COMMENT '所属用户',
    `name`        VARCHAR(60) NOT NULL COMMENT '收藏夹名称',
    `sort_no`     INT         NOT NULL DEFAULT 0 COMMENT '排序号（小的在前）',
    `is_default`  TINYINT     NOT NULL DEFAULT 0 COMMENT '1=默认收藏夹，不可删除',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_name` (`user_id`, `name`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='收藏夹';

CREATE TABLE IF NOT EXISTS `user_favorite`
(
    `id`           BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`      BIGINT        NOT NULL COMMENT '收藏人',
    `folder_id`    BIGINT        DEFAULT NULL COMMENT '所属收藏夹，空=未分类',
    `target_type`  VARCHAR(20)   NOT NULL COMMENT 'MESSAGE/SESSION/CHUNK/HALL',
    `target_id`    BIGINT        NOT NULL COMMENT '目标主键（按 target_type 解释）',
    `session_id`   BIGINT        DEFAULT NULL COMMENT '冗余：原会话，用于"查看原对话"',
    `message_id`   BIGINT        DEFAULT NULL COMMENT '冗余：原消息，用于定位到具体回答',
    `title`        VARCHAR(200)  NOT NULL COMMENT '快照：标题',
    `excerpt`      VARCHAR(2000) NOT NULL COMMENT '快照：正文（回答或条文原文，超长截断）',
    `sources_json` JSON          DEFAULT NULL COMMENT '快照：引用来源列表',
    `note`         VARCHAR(500)  DEFAULT NULL COMMENT '个人备注',
    `tags`         VARCHAR(200)  DEFAULT NULL COMMENT '标签，逗号分隔',
    `create_time`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '收藏时间',
    `update_time`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_target` (`user_id`, `target_type`, `target_id`),
    KEY `idx_user_folder_time` (`user_id`, `folder_id`, `create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='用户收藏（半快照）';

-- -----------------------------------------------------------------------------
-- 5. 问答大厅：策展式公开问答 + 点赞 + 举报
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `hall_post`
(
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `session_id`    BIGINT       DEFAULT NULL COMMENT '来源会话',
    `message_id`    BIGINT       DEFAULT NULL COMMENT '来源回答',
    `user_id`       BIGINT       NOT NULL COMMENT '发布人',
    `anonymous`     TINYINT      NOT NULL DEFAULT 1 COMMENT '是否匿名展示（1=前台显示"业主 L***"）',
    `question`      VARCHAR(300) NOT NULL COMMENT '问题标题',
    `answer`        TEXT         NOT NULL COMMENT '答案快照',
    `sources_json`  JSON         DEFAULT NULL COMMENT '引用快照',
    `category`      VARCHAR(32)  DEFAULT NULL COMMENT '分类：水电/防水/瓦工…',
    `tags`          VARCHAR(200) DEFAULT NULL COMMENT '标签',
    `like_count`    INT          NOT NULL DEFAULT 0 COMMENT '点赞数',
    `view_count`    INT          NOT NULL DEFAULT 0 COMMENT '浏览数',
    `fav_count`     INT          NOT NULL DEFAULT 0 COMMENT '被收藏数',
    `status`        VARCHAR(20)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/PUBLISHED/HIDDEN/REJECTED',
    `featured`      TINYINT      NOT NULL DEFAULT 0 COMMENT '是否精选（置顶展示）',
    `reviewer_id`   BIGINT       DEFAULT NULL COMMENT '审核人',
    `review_remark` VARCHAR(300) DEFAULT NULL COMMENT '审核意见',
    `create_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_status_cat_time` (`status`, `category`, `create_time`),
    KEY `idx_featured` (`featured`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='大厅问答';

CREATE TABLE IF NOT EXISTS `hall_like`
(
    `id`          BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
    `post_id`     BIGINT   NOT NULL COMMENT '问答 ID',
    `user_id`     BIGINT   NOT NULL COMMENT '点赞人',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '点赞时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_post_user` (`post_id`, `user_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='大厅点赞';

CREATE TABLE IF NOT EXISTS `hall_report`
(
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `post_id`     BIGINT       NOT NULL COMMENT '被举报问答',
    `user_id`     BIGINT       NOT NULL COMMENT '举报人',
    `reason`      VARCHAR(300) NOT NULL COMMENT '举报理由',
    `status`      VARCHAR(20)  NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/HANDLED/IGNORED',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '举报时间',
    PRIMARY KEY (`id`),
    KEY `idx_status` (`status`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='大厅举报';

-- -----------------------------------------------------------------------------
-- 6. 系统配置（键值对；目前用于全局存储根目录，超管可在后台修改）
--    三级存储路径：sys_config 全局根目录 → crawl_task.storage_dir 任务子目录 → 单文件相对路径
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `sys_config`
(
    `config_key`   VARCHAR(80)  NOT NULL COMMENT '配置键，如 storage.root',
    `config_value` VARCHAR(500) DEFAULT NULL COMMENT '配置值',
    `description`  VARCHAR(200) DEFAULT NULL COMMENT '说明',
    `update_by`    BIGINT       DEFAULT NULL COMMENT '最后修改人',
    `update_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
    PRIMARY KEY (`config_key`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='系统配置';

INSERT INTO `sys_config` (`config_key`, `config_value`, `description`)
SELECT 'storage.root', NULL, '文件存储根目录（绝对路径；为空则使用 application.yml 的 app.storage.root）'
WHERE NOT EXISTS (SELECT 1 FROM `sys_config` WHERE `config_key` = 'storage.root');

-- -----------------------------------------------------------------------------
-- 7. V2.7：内置技能结构化报告运行快照
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `skill_run`
(
    `id`           BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`      BIGINT      NOT NULL COMMENT '所属用户',
    `skill_code`   VARCHAR(40) NOT NULL COMMENT '技能编码',
    `skill_name`   VARCHAR(80)   DEFAULT NULL COMMENT '技能名称快照',
    `status`       VARCHAR(20) NOT NULL DEFAULT 'DONE' COMMENT 'DONE / NEED_PARAMS / NO_HIT',
    `input_json`   TEXT COMMENT '参数快照',
    `report_json`  MEDIUMTEXT COMMENT '结构化报告快照 JSON',
    `sources_json` MEDIUMTEXT COMMENT '溯源快照 JSON',
    `question`     VARCHAR(500)  DEFAULT NULL COMMENT '用户补充问题',
    `model`        VARCHAR(60)   DEFAULT NULL COMMENT '生成模型',
    `latency_ms`   BIGINT        DEFAULT NULL COMMENT '生成耗时(ms)',
    `estimate`     TINYINT     NOT NULL DEFAULT 0 COMMENT '是否含经验估算',
    `session_id`   BIGINT        DEFAULT NULL COMMENT '关联会话',
    `create_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_skill_run_user` (`user_id`, `create_time`),
    KEY `idx_skill_run_code` (`skill_code`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='内置技能结构化报告运行快照';

-- ---------------------------------------------------------------------
-- V2.8：商家 / 商城子系统（存量库增量，一次性执行）
-- ---------------------------------------------------------------------

ALTER TABLE `sys_user`
    ADD COLUMN `merchant_id` BIGINT NULL COMMENT '所属商家 ID（MERCHANT 角色必填）';

CREATE TABLE IF NOT EXISTS `merchant`
(
    `id`                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `name`              VARCHAR(200) NOT NULL COMMENT '企业名称',
    `credit_code`       VARCHAR(64)  DEFAULT NULL COMMENT '统一社会信用代码',
    `category`          VARCHAR(64)  DEFAULT NULL COMMENT '主营品类',
    `contact_name`      VARCHAR(64)  DEFAULT NULL COMMENT '联系人',
    `contact_phone`     VARCHAR(32)  DEFAULT NULL COMMENT '联系电话',
    `contact_email`     VARCHAR(128) DEFAULT NULL COMMENT '联系邮箱',
    `intro`             VARCHAR(1000) DEFAULT NULL COMMENT '店铺简介',
    `qualification_url` VARCHAR(500) DEFAULT NULL COMMENT '资质附件相对路径',
    `status`            VARCHAR(20)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/APPROVED/REJECTED/DISABLED',
    `audit_by`          BIGINT       DEFAULT NULL COMMENT '审核人',
    `audit_reason`      VARCHAR(500) DEFAULT NULL COMMENT '驳回/停用原因',
    `bound_user_id`     BIGINT       DEFAULT NULL COMMENT '审核通过后创建的商家账号 ID',
    `create_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_credit_code` (`credit_code`),
    KEY `idx_merchant_status` (`status`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='商家入驻与资质';

CREATE TABLE IF NOT EXISTS `merchant_audit_log`
(
    `id`           BIGINT      NOT NULL AUTO_INCREMENT,
    `merchant_id`  BIGINT      NOT NULL COMMENT '商家 ID',
    `action`       VARCHAR(40) NOT NULL COMMENT 'APPLY/APPROVE/REJECT/DISABLE/ENABLE/CREATE_ACCOUNT',
    `from_status`  VARCHAR(20) DEFAULT NULL,
    `to_status`    VARCHAR(20) DEFAULT NULL,
    `operator_id`  BIGINT      DEFAULT NULL COMMENT '操作人（匿名申请为空）',
    `reason`       VARCHAR(500) DEFAULT NULL,
    `create_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_audit_merchant` (`merchant_id`, `create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='商家审核留痕';

CREATE TABLE IF NOT EXISTS `product`
(
    `id`           BIGINT        NOT NULL AUTO_INCREMENT,
    `merchant_id`  BIGINT        NOT NULL COMMENT '所属商家（服务端强制隔离）',
    `title`        VARCHAR(200)  NOT NULL COMMENT '商品名称',
    `category`     VARCHAR(64)   DEFAULT NULL COMMENT '材料品类：瓷砖/板材/涂料/卫浴/五金等',
    `spec`         VARCHAR(200)  DEFAULT NULL COMMENT '规格',
    `price_min`    DECIMAL(12, 2) DEFAULT NULL COMMENT '价格区间下限（元）',
    `price_max`    DECIMAL(12, 2) DEFAULT NULL COMMENT '价格区间上限（元）',
    `detail_url`   VARCHAR(1000) DEFAULT NULL COMMENT '商品详情外链',
    `image_url`    VARCHAR(500)  DEFAULT NULL COMMENT '图片相对路径或外链',
    `description`  VARCHAR(1000) DEFAULT NULL COMMENT '商品描述（合规扫描对象）',
    `audit_status` VARCHAR(20)   NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/PENDING/APPROVED/REJECTED',
    `sale_status`  VARCHAR(20)   NOT NULL DEFAULT 'ON_SALE' COMMENT 'ON_SALE/OFF_SHELF',
    `audit_by`     BIGINT        DEFAULT NULL,
    `audit_reason` VARCHAR(500)  DEFAULT NULL,
    `create_time`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_product_merchant` (`merchant_id`, `audit_status`, `sale_status`),
    KEY `idx_product_category` (`category`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='商家商品';

CREATE TABLE IF NOT EXISTS `product_tag`
(
    `id`         BIGINT      NOT NULL AUTO_INCREMENT,
    `product_id` BIGINT      NOT NULL,
    `tag_type`   VARCHAR(24) NOT NULL COMMENT 'SCENE/STYLE/BUDGET/LAYOUT/MATERIAL',
    `tag_value`  VARCHAR(64) NOT NULL,
    PRIMARY KEY (`id`),
    KEY `idx_tag_product` (`product_id`, `tag_type`),
    KEY `idx_tag_value` (`tag_type`, `tag_value`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='商品五维场景标签';

CREATE TABLE IF NOT EXISTS `product_click`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT,
    `product_id`  BIGINT      NOT NULL,
    `merchant_id` BIGINT      NOT NULL,
    `user_id`     BIGINT      DEFAULT NULL COMMENT '点击业主（仅用于去重统计，不出商家接口）',
    `message_id`  BIGINT      DEFAULT NULL COMMENT '来自哪条回答',
    `source`      VARCHAR(20) NOT NULL DEFAULT 'MALL' COMMENT 'CHAT/MALL',
    `scene`       VARCHAR(64) DEFAULT NULL COMMENT '命中场景',
    `position`    INT         DEFAULT NULL COMMENT '卡片位置',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_click_merchant_time` (`merchant_id`, `create_time`),
    KEY `idx_click_product` (`product_id`, `create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='商品曝光点击埋点';

CREATE TABLE IF NOT EXISTS `demand_signal`
(
    `id`             BIGINT      NOT NULL AUTO_INCREMENT,
    `signal_date`    DATE        NOT NULL COMMENT '统计日',
    `dimension`      VARCHAR(24) NOT NULL COMMENT 'SCENE/CATEGORY/BUDGET/LAYOUT/QUESTION',
    `dim_value`      VARCHAR(80) NOT NULL COMMENT '脱敏后的分组值',
    `question_count` INT         NOT NULL DEFAULT 0 COMMENT '关联问题数',
    `click_count`    INT         NOT NULL DEFAULT 0 COMMENT '关联点击数',
    `user_count`     INT         NOT NULL DEFAULT 0 COMMENT '去重业主数（仅计数）',
    `create_time`    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_signal` (`signal_date`, `dimension`, `dim_value`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='业主需求脱敏日聚合（不含任何原文与身份）';

CREATE TABLE IF NOT EXISTS `merchant_insight_log`
(
    `id`           BIGINT       NOT NULL AUTO_INCREMENT,
    `merchant_id`  BIGINT       NOT NULL,
    `user_id`      BIGINT       NOT NULL,
    `question`     VARCHAR(500) NOT NULL COMMENT '商家提问',
    `answer`       TEXT COMMENT 'AI 解读（基于聚合指标）',
    `metrics_json` MEDIUMTEXT COMMENT '本次注入的聚合指标快照',
    `model`        VARCHAR(60)  DEFAULT NULL,
    `latency_ms`   BIGINT       DEFAULT NULL,
    `create_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_insight_merchant` (`merchant_id`, `create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='商家 AI 趋势解读留痕';

-- V2.9 增量：平台商品目录 / 业主-商家私聊（幂等，与 ensure-v2.sql 一致）
-- ============================================================
-- V2.9：平台商品区 / 站内商品详情终点 / 业主-商家一对一私聊
-- 说明：同样由 SchemaGuard 每次启动执行，所有 DDL / DML 必须幂等。
-- ============================================================

-- 平台商品目录（淘宝 / 天猫 / 京东 / 拼多多 / 苏宁等主流购物平台）
-- detail_url 为空时，服务端按 platform + search_key 生成该平台站内商品页 URL，
-- 保证「查看详情」永远直达对应平台，不会误落到站内详情终点。
CREATE TABLE IF NOT EXISTS `platform_product`
(
    `id`           BIGINT        NOT NULL AUTO_INCREMENT,
    `platform`     VARCHAR(32)   NOT NULL COMMENT '来源平台：淘宝/天猫/京东/拼多多/苏宁',
    `title`        VARCHAR(200)  NOT NULL COMMENT '商品名称',
    `category`     VARCHAR(64)   DEFAULT NULL COMMENT '品类',
    `spec`         VARCHAR(200)  DEFAULT NULL COMMENT '规格 / 基础信息',
    `price_min`    DECIMAL(12, 2) DEFAULT NULL COMMENT '参考价下限（元）',
    `price_max`    DECIMAL(12, 2) DEFAULT NULL COMMENT '参考价上限（元）',
    `image_url`    VARCHAR(500)  DEFAULT NULL COMMENT '商品主图，前端加载失败时回退占位图',
    `detail_url`   VARCHAR(1000) DEFAULT NULL COMMENT '平台商品详情页；为空则用 search_key 生成平台站内商品页',
    `search_key`   VARCHAR(200)  DEFAULT NULL COMMENT '平台站内搜索词',
    `description`  VARCHAR(1000) DEFAULT NULL COMMENT '基础介绍',
    `keywords`     VARCHAR(300)  DEFAULT NULL COMMENT '检索关键词（空格分隔）',
    `status`       VARCHAR(20)   NOT NULL DEFAULT 'ON' COMMENT 'ON / OFF',
    `create_time`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_platform_status` (`platform`, `status`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='平台商品目录（业主端平台商品区）';

-- 业主与入驻商家的一对一会话：uk_owner_merchant 保证同一对身份只有一个会话
CREATE TABLE IF NOT EXISTS `dm_conversation`
(
    `id`               BIGINT       NOT NULL AUTO_INCREMENT,
    `owner_id`         BIGINT       NOT NULL COMMENT '业主用户 ID',
    `merchant_id`      BIGINT       NOT NULL COMMENT '入驻商家 ID',
    `product_id`       BIGINT       DEFAULT NULL COMMENT '发起会话时关联的商品（可空）',
    `title`            VARCHAR(200) DEFAULT NULL COMMENT '会话标题（商品名 / 商家名）',
    `status`           VARCHAR(20)  NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN / CLOSED',
    `last_message`     VARCHAR(500) DEFAULT NULL COMMENT '最后一条消息摘要',
    `last_message_at`  DATETIME     DEFAULT NULL,
    `owner_unread`     INT          NOT NULL DEFAULT 0,
    `merchant_unread`  INT          NOT NULL DEFAULT 0,
    `create_time`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_owner_merchant` (`owner_id`, `merchant_id`),
    KEY `idx_dm_merchant` (`merchant_id`, `last_message_at`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='业主-商家一对一私聊会话';

CREATE TABLE IF NOT EXISTS `dm_message`
(
    `id`               BIGINT       NOT NULL AUTO_INCREMENT,
    `conversation_id`  BIGINT       NOT NULL COMMENT '会话 ID',
    `sender_role`      VARCHAR(20)  NOT NULL COMMENT 'OWNER / MERCHANT',
    `sender_id`        BIGINT       NOT NULL COMMENT '发送者用户 ID',
    `content`          VARCHAR(1000) NOT NULL COMMENT '消息正文',
    `read_flag`        TINYINT      NOT NULL DEFAULT 0 COMMENT '对方是否已读',
    `create_time`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_dm_msg_conv` (`conversation_id`, `id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='业主-商家私聊消息';

-- 演示商品主图（V2.9.1）：改用 frontend/public/products 下的本地 SVG。
-- 旧的 picsum.photos 外链在网络不通时会长时间挂起，导致商品卡片白屏；
-- 这里只覆盖空值或旧外链，商家后来自己填写的图片地址保持不变，重复执行幂等。
UPDATE `product`
SET `image_url` = CONCAT('/products/product-', `id`, '.svg')
WHERE `id` IN (1, 2, 3, 4, 5, 6)
  AND (`image_url` IS NULL OR `image_url` LIKE 'https://picsum.photos/%');

UPDATE `platform_product`
SET `image_url` = CONCAT('/products/platform-', `id`, '.svg')
WHERE `image_url` IS NULL OR `image_url` LIKE 'https://picsum.photos/%';


-- ============================================================
-- V2.9.2 演示数据：商家需求趋势看板（幂等，只补空白图表）
-- 看板读 demand_signal 日聚合与 product_click 计数；演示环境常因
-- BUDGET / LAYOUT 无记录、点击表为空而出现空白图表。这里按相对今天
-- 生成最近 30 天脱敏样本，使 7 日与 30 日窗口的七张图都有数据。
-- INSERT IGNORE 依赖 uk_signal 唯一键，重复启动不累加、不覆盖真实数据。
-- ============================================================

INSERT IGNORE INTO `demand_signal`
(`signal_date`, `dimension`, `dim_value`, `question_count`, `click_count`, `user_count`)
SELECT DATE_SUB(CURDATE(), INTERVAL d.n DAY),
       v.dim, v.val,
       CASE WHEN d.n < 7 THEN v.q + 2 WHEN d.n < 14 THEN v.q + 1 ELSE v.q END + MOD(d.n, 3),
       CASE WHEN v.dim = 'CATEGORY' THEN 1 + MOD(d.n, 4) ELSE 0 END,
       1 + MOD(d.n, 3)
FROM (
    SELECT 0 AS n
    UNION ALL SELECT 1 AS n
    UNION ALL SELECT 2 AS n
    UNION ALL SELECT 3 AS n
    UNION ALL SELECT 4 AS n
    UNION ALL SELECT 5 AS n
    UNION ALL SELECT 6 AS n
    UNION ALL SELECT 7 AS n
    UNION ALL SELECT 8 AS n
    UNION ALL SELECT 9 AS n
    UNION ALL SELECT 10 AS n
    UNION ALL SELECT 11 AS n
    UNION ALL SELECT 12 AS n
    UNION ALL SELECT 13 AS n
    UNION ALL SELECT 14 AS n
    UNION ALL SELECT 15 AS n
    UNION ALL SELECT 16 AS n
    UNION ALL SELECT 17 AS n
    UNION ALL SELECT 18 AS n
    UNION ALL SELECT 19 AS n
    UNION ALL SELECT 20 AS n
    UNION ALL SELECT 21 AS n
    UNION ALL SELECT 22 AS n
    UNION ALL SELECT 23 AS n
    UNION ALL SELECT 24 AS n
    UNION ALL SELECT 25 AS n
    UNION ALL SELECT 26 AS n
    UNION ALL SELECT 27 AS n
    UNION ALL SELECT 28 AS n
    UNION ALL SELECT 29 AS n
) d
CROSS JOIN (
    SELECT 'QUESTION' AS dim, '防水' AS val, 3 AS q
    UNION ALL SELECT 'QUESTION', '验收', 2
    UNION ALL SELECT 'QUESTION', '预算', 2
    UNION ALL SELECT 'QUESTION', '材料', 2
    UNION ALL SELECT 'QUESTION', '环保', 2
    UNION ALL SELECT 'QUESTION', '施工', 2
    UNION ALL SELECT 'QUESTION', '售后', 1
    UNION ALL SELECT 'QUESTION', '渗漏', 2
    UNION ALL SELECT 'QUESTION', '开裂', 1
    UNION ALL SELECT 'QUESTION', '风格', 1
    UNION ALL SELECT 'QUESTION', '户型', 1
    UNION ALL SELECT 'QUESTION', '其他咨询', 1
    UNION ALL SELECT 'SCENE', '卫生间', 3
    UNION ALL SELECT 'SCENE', '防水', 3
    UNION ALL SELECT 'SCENE', '厨房', 2
    UNION ALL SELECT 'SCENE', '瓷砖', 2
    UNION ALL SELECT 'SCENE', '墙面', 2
    UNION ALL SELECT 'SCENE', '电气', 1
    UNION ALL SELECT 'SCENE', '给排水', 2
    UNION ALL SELECT 'SCENE', '验收', 2
    UNION ALL SELECT 'SCENE', '软装', 1
    UNION ALL SELECT 'SCENE', '屋面', 1
    UNION ALL SELECT 'SCENE', '地下室', 1
    UNION ALL SELECT 'SCENE', '采暖', 1
    UNION ALL SELECT 'CATEGORY', '涂料', 3
    UNION ALL SELECT 'CATEGORY', '卷材', 2
    UNION ALL SELECT 'CATEGORY', '板材', 2
    UNION ALL SELECT 'CATEGORY', '五金', 2
    UNION ALL SELECT 'CATEGORY', '地板', 1
    UNION ALL SELECT 'CATEGORY', '门窗', 1
    UNION ALL SELECT 'CATEGORY', '灯具', 1
    UNION ALL SELECT 'CATEGORY', '洁具', 1
    UNION ALL SELECT 'CATEGORY', '橱柜', 1
    UNION ALL SELECT 'BUDGET', '≤5万', 2
    UNION ALL SELECT 'BUDGET', '5–15万', 3
    UNION ALL SELECT 'BUDGET', '15–30万', 2
    UNION ALL SELECT 'BUDGET', '≥30万', 1
    UNION ALL SELECT 'LAYOUT', '小户型', 3
    UNION ALL SELECT 'LAYOUT', '通用户型', 2
    UNION ALL SELECT 'LAYOUT', '大户型', 1
    UNION ALL SELECT 'STYLE', '极简', 1
    UNION ALL SELECT 'STYLE', '原木', 1
    UNION ALL SELECT 'STYLE', '新中式', 1
    UNION ALL SELECT 'STYLE', '奶油风', 1
    UNION ALL SELECT 'STYLE', '现代简约', 1
) v;

-- 商品点击 Top：按商品与日期铺开，仅当该商家近 30 日无点击时补入，避免重启重复插入
INSERT INTO `product_click`
(`product_id`, `merchant_id`, `user_id`, `source`, `scene`, `position`, `create_time`)
SELECT p.`id`, p.`merchant_id`, NULL, 'MALL', '卫生间', 1,
       DATE_SUB(NOW(), INTERVAL d.n DAY)
FROM `product` p
CROSS JOIN (
    SELECT 0 AS n
    UNION ALL SELECT 1 AS n
    UNION ALL SELECT 2 AS n
    UNION ALL SELECT 3 AS n
    UNION ALL SELECT 4 AS n
    UNION ALL SELECT 5 AS n
    UNION ALL SELECT 6 AS n
    UNION ALL SELECT 7 AS n
    UNION ALL SELECT 8 AS n
    UNION ALL SELECT 9 AS n
    UNION ALL SELECT 10 AS n
    UNION ALL SELECT 11 AS n
    UNION ALL SELECT 12 AS n
    UNION ALL SELECT 13 AS n
    UNION ALL SELECT 14 AS n
    UNION ALL SELECT 15 AS n
    UNION ALL SELECT 16 AS n
    UNION ALL SELECT 17 AS n
    UNION ALL SELECT 18 AS n
    UNION ALL SELECT 19 AS n
    UNION ALL SELECT 20 AS n
    UNION ALL SELECT 21 AS n
    UNION ALL SELECT 22 AS n
    UNION ALL SELECT 23 AS n
    UNION ALL SELECT 24 AS n
    UNION ALL SELECT 25 AS n
    UNION ALL SELECT 26 AS n
    UNION ALL SELECT 27 AS n
    UNION ALL SELECT 28 AS n
    UNION ALL SELECT 29 AS n
) d
WHERE p.`merchant_id` IS NOT NULL
  AND MOD(p.`id` + d.n, 2) = 0
  AND NOT EXISTS (
      SELECT 1 FROM (SELECT `merchant_id`, `create_time` FROM `product_click`) x
      WHERE x.`merchant_id` = p.`merchant_id`
        AND x.`create_time` >= CURDATE() - INTERVAL 29 DAY
  );
