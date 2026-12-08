-- =============================================================================
--  V2.0 幂等补齐脚本（应用启动时自动执行，无需手工跑 mysql）
--  与 sql/schema.sql、sql/migration_v2.sql 保持同一份定义，区别只有两点：
--    1. 全部使用 CREATE TABLE IF NOT EXISTS，重复执行不会报错、不会清数据；
--    2. 不包含 ALTER TABLE（MySQL 8 不支持 ADD COLUMN IF NOT EXISTS），
--       加字段那部分由 sql/migration_v2.sql 负责，已在该脚本中一次性完成。
--  目的：从旧版本升级或换一台机器部署时，忘记执行迁移脚本也不会因为"表不存在"
--        导致收藏/大厅/爬虫控制台整块功能 500。
-- =============================================================================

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

CREATE TABLE IF NOT EXISTS `crawl_page`
(
    `id`           BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `task_id`      BIGINT        NOT NULL COMMENT '所属任务',
    `url`          VARCHAR(1000) NOT NULL COMMENT '页面地址',
    `url_hash`     CHAR(64)      NOT NULL COMMENT 'URL 的 SHA-256',
    `depth`        INT           NOT NULL DEFAULT 0 COMMENT 'BFS 遍历深度',
    `http_status`  INT           DEFAULT NULL COMMENT 'HTTP 状态码',
    `content_type` VARCHAR(80)   DEFAULT NULL COMMENT '响应内容类型',
    `title`        VARCHAR(300)  DEFAULT NULL COMMENT '页面标题',
    `char_count`   INT           DEFAULT NULL COMMENT '抽取正文字符数',
    `result`       VARCHAR(20)   NOT NULL COMMENT 'SAVED/DUPLICATE/TOO_SHORT/ROBOTS_DENY/HTTP_ERROR/PARSE_ERROR',
    `reason`       VARCHAR(300)  DEFAULT NULL COMMENT '人可读的原因说明',
    `file_path`    VARCHAR(500)  DEFAULT NULL COMMENT '落地文件（相对存储根目录）',
    `file_size`    BIGINT        DEFAULT NULL COMMENT '文件字节数',
    `duration_ms`  INT           DEFAULT NULL COMMENT '单页耗时（毫秒）',
    `create_time`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_task_url` (`task_id`, `url_hash`),
    KEY `idx_task_result` (`task_id`, `result`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='爬虫页面级抓取明细';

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
    `session_id`   BIGINT        DEFAULT NULL COMMENT '冗余：原会话',
    `message_id`   BIGINT        DEFAULT NULL COMMENT '冗余：原消息',
    `title`        VARCHAR(200)  NOT NULL COMMENT '快照：标题',
    `excerpt`      VARCHAR(2000) NOT NULL COMMENT '快照：正文',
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

CREATE TABLE IF NOT EXISTS `hall_post`
(
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `session_id`    BIGINT       DEFAULT NULL COMMENT '来源会话',
    `message_id`    BIGINT       DEFAULT NULL COMMENT '来源回答',
    `user_id`       BIGINT       NOT NULL COMMENT '发布人',
    `anonymous`     TINYINT      NOT NULL DEFAULT 1 COMMENT '是否匿名展示',
    `question`      VARCHAR(300) NOT NULL COMMENT '问题标题',
    `answer`        TEXT         NOT NULL COMMENT '答案快照',
    `sources_json`  JSON         DEFAULT NULL COMMENT '引用快照',
    `category`      VARCHAR(32)  DEFAULT NULL COMMENT '分类',
    `tags`          VARCHAR(200) DEFAULT NULL COMMENT '标签',
    `like_count`    INT          NOT NULL DEFAULT 0 COMMENT '点赞数',
    `view_count`    INT          NOT NULL DEFAULT 0 COMMENT '浏览数',
    `fav_count`     INT          NOT NULL DEFAULT 0 COMMENT '被收藏数',
    `status`        VARCHAR(20)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/PUBLISHED/HIDDEN/REJECTED',
    `featured`      TINYINT      NOT NULL DEFAULT 0 COMMENT '是否精选',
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

CREATE TABLE IF NOT EXISTS `sys_change_log`
(
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `version`     VARCHAR(20)  NOT NULL COMMENT '版本号，如 V2.3',
    `title`       VARCHAR(100) NOT NULL COMMENT '迭代标题',
    `content`     TEXT         NOT NULL COMMENT '变更内容，一行一条',
    `created_by`  VARCHAR(50)  DEFAULT NULL COMMENT '记录人（用户名）',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '记录时间',
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_version` (`version`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='系统迭代日志';

-- 预置历史迭代（只在表为空时插入一次）
INSERT INTO `sys_change_log` (`version`, `title`, `content`, `created_by`)
SELECT t.version, t.title, t.content, 'system'
FROM (
    SELECT 'V1.0' AS version, '初版上线：RAG 问答全链路' AS title,
           '文档上传 / PDF 解析 / 切片入库\nBM25 关键词 + 向量双路召回，RRF 融合\nCrossEncoder 重排提升相关性\n多轮会话问答、引用编号溯源\n管理后台：用户 / 知识库 / 运营统计' AS content
    UNION ALL
    SELECT 'V2.0', '收藏、知识大厅与爬虫控制台',
           '个人收藏：收藏夹 + 半快照收藏（原对象删除仍可回看）\n问答大厅：策展制公开、点赞 / 举报 / 热度排序，无引用来源的回答拒绝公开\n爬虫控制台：续爬、逐页明细、任务级存储子目录\n检索质量埋点：零命中率、平均引用数、规范引用榜\n存储根目录后台可配置（防穿越校验）\n接口数 38 → 66'
    UNION ALL
    SELECT 'V2.1', '接入云端托管模型与模型自检',
           '生成 / 向量 / 重排切换云端托管，业务代码零改动\n重排客户端支持 XINFERENCE / DASHSCOPE 双协议\n新增 GET /api/system/model-check 三路连通性自检\n修复重排 base-url 双拼路径 404（此前重排一直静默降级）\n新增引用编号越界自动清理（CitationSanitizer），编号幻觉率可统计'
    UNION ALL
    SELECT 'V2.2', '三家模型分工与防幻觉闸门',
           '生成切 DeepSeek（deepseek-chat），向量 / 重排切硅基流动 bge-m3 / bge-reranker-v2-m3（免费）\n换 embedding 模型后全部切片重新向量化\n新增重排相关性闸门：最高重排分低于阈值直接拒答，不调用大模型\n口语化提问召回验证通过（"洗澡那片墙" 命中 "淋浴区上翻 1800mm"）'
    UNION ALL
    SELECT 'V2.3', '相关度输出规则与格式修复',
           '溯源原文输出规则：最高相关度 < 0.2 拒答；存在 ≥ 0.8 高相关时只保留 > 0.5；降序最多输出 5 条\n新增系统迭代日志（本页面），记录每次版本变更\n回答文本去除 Markdown 星号外露（后端入库前清理 + 前端渲染兜底）'
    UNION ALL
    SELECT 'V2.4', '性能与质量三梯队升级：语料扩容、消融评测、流式输出与语义缓存',
           '爬虫通道实测打通，知识库从 18 片扩至 926 片（10 篇国标/行标文档）\n建成评测集（40 正例 + 5 越界反例）与消融实验：融合检索 H@1=0.75 最佳，形成《07-消融实验报告》\n运营趋势看板上线（回答量 / 零命中 / 耗时 / 引用数四趋势图）\n回答改为 SSE 流式输出，首字延迟 3~5s → 2.15s\n检索前查询改写：口语问题自动转规范术语，仅作用于检索\n语义缓存：相似问题秒回历史答案（阈值 0.93 + TTL 6h + 语料变更自动失效），命中提速 5 倍'
    UNION ALL
    SELECT 'V2.5', 'AI智能爬虫、我的房屋与问答双模式',
           'AI 智能爬虫：一句话描述目标，LLM 自动规划搜索词 → 联网搜索 → 抓取 → AI 相关性评分 → 人工审核池，无需手填网址\n我的房屋：登记已建成/期望房屋档案（面积、户型、预算等），问答注入个性化上下文，支持一键生成装修建议\n问答双模式：国标溯源（默认）/ 联网热点（汇总互联网回答并标注来源链接，显著提示"非国家标准仅供参考"），均支持流式输出\n联网搜索修复：搜狗为主引擎（DDG 不可达、Bing 对无 JS 客户端中文口语查询降级），浏览器 UA + UTF-8 URL 直传编码'
) t
WHERE NOT EXISTS (SELECT 1 FROM `sys_change_log`);

-- ----------------------------
-- V2.5：我的房屋档案（业主登记房屋参数，问答时注入个性化上下文）
-- ----------------------------
CREATE TABLE IF NOT EXISTS `user_house`
(
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`     BIGINT       NOT NULL COMMENT '所属用户',
    `house_type`  VARCHAR(20)  NOT NULL COMMENT '房屋类型：BUILT 已建成 / EXPECTED 期望房屋',
    `location`    VARCHAR(100) DEFAULT NULL COMMENT '小区或城市',
    `area`        DECIMAL(8, 2) DEFAULT NULL COMMENT '建筑面积（㎡）',
    `layout`      VARCHAR(50) DEFAULT NULL COMMENT '户型，如三室两厅两卫',
    `floor_info`  VARCHAR(100) DEFAULT NULL COMMENT '楼层情况',
    `budget_wan`  DECIMAL(10, 2) DEFAULT NULL COMMENT '装修预算（万元）',
    `notes`       VARCHAR(500) DEFAULT NULL COMMENT '装修风格或特殊需求备注',
    `is_default`  TINYINT      NOT NULL DEFAULT 0 COMMENT '是否问答默认上下文',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_house_user` (`user_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='我的房屋档案';

-- ----------------------------
-- V2.5：房屋装修建议历史（落库保存，回看不再重复生成、不再重复消耗 token）
-- 存"快照"而非引用：房屋档案被修改/删除后，历史建议仍能自证当时参数与溯源原文
-- ----------------------------
CREATE TABLE IF NOT EXISTS `house_advice`
(
    `id`            BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`       BIGINT      NOT NULL COMMENT '所属用户',
    `house_id`      BIGINT      NOT NULL COMMENT '房屋档案',
    `house_profile` VARCHAR(1000) DEFAULT NULL COMMENT '生成时的房屋参数快照',
    `question`      VARCHAR(1000) DEFAULT NULL COMMENT '送检索的组题',
    `answer`        MEDIUMTEXT COMMENT '建议全文',
    `model`         VARCHAR(50)  DEFAULT NULL COMMENT '生成模型',
    `latency_ms`    BIGINT       DEFAULT NULL COMMENT '生成耗时(ms)',
    `sources_json`  MEDIUMTEXT COMMENT '溯源快照 JSON',
    `create_time`   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '生成时间',
    PRIMARY KEY (`id`),
    KEY `idx_house_advice_house` (`house_id`, `create_time`),
    KEY `idx_house_advice_user` (`user_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='房屋装修建议历史';

-- ----------------------------
-- V2.6：动态验证码 / 密码重置凭据
-- 只存验证码哈希，不存明文；本项目不发送短信，target 一律为邮箱地址
-- ----------------------------
CREATE TABLE IF NOT EXISTS `verify_code`
(
    `id`                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `scene`             VARCHAR(32)  NOT NULL COMMENT '场景：REGISTER 注册 / BIND_CONTACT 改绑 / RESET_PASSWORD 找回密码',
    `target`            VARCHAR(120) NOT NULL COMMENT '接收目标（邮箱地址）',
    `code_hash`         VARCHAR(128) NOT NULL COMMENT '验证码 SHA-256 摘要，不存明文',
    `expire_time`       DATETIME     NOT NULL COMMENT '过期时间',
    `used`              TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已使用/作废',
    `attempts`          INT          NOT NULL DEFAULT 0 COMMENT '校验失败次数',
    `reset_token`       VARCHAR(64)  DEFAULT NULL COMMENT '校验通过后签发的一次性重置凭据',
    `reset_expire_time` DATETIME     DEFAULT NULL COMMENT '重置凭据过期时间',
    `ip`                VARCHAR(64)  DEFAULT NULL COMMENT '请求来源 IP',
    `create_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_verify_target` (`target`, `scene`, `create_time`),
    KEY `idx_verify_reset` (`reset_token`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='动态验证码与密码重置凭据（不存明文）';

-- ----------------------------
-- V2.7：内置技能结构化报告运行快照
-- 存参数/报告/溯源三份快照，导出直接读快照、不重新调用大模型
-- ----------------------------
CREATE TABLE IF NOT EXISTS `skill_run`
(
    `id`           BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`      BIGINT      NOT NULL COMMENT '所属用户',
    `skill_code`   VARCHAR(40) NOT NULL COMMENT '技能编码',
    `skill_name`   VARCHAR(80)   DEFAULT NULL COMMENT '技能名称快照',
    `status`       VARCHAR(20) NOT NULL DEFAULT 'DONE' COMMENT 'DONE 已完成 / NEED_PARAMS 待补参 / NO_HIT 无依据',
    `input_json`   TEXT COMMENT '参数快照（含房屋档案字段）',
    `report_json`  MEDIUMTEXT COMMENT '结构化报告快照 JSON',
    `sources_json` MEDIUMTEXT COMMENT '溯源快照 JSON',
    `question`     VARCHAR(500)  DEFAULT NULL COMMENT '用户补充问题',
    `model`        VARCHAR(60)   DEFAULT NULL COMMENT '生成模型',
    `latency_ms`   BIGINT        DEFAULT NULL COMMENT '生成耗时(ms)',
    `estimate`     TINYINT     NOT NULL DEFAULT 0 COMMENT '是否含经验估算（非国家标准）',
    `session_id`   BIGINT        DEFAULT NULL COMMENT '关联会话（多轮参数补齐）',
    `create_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_skill_run_user` (`user_id`, `create_time`),
    KEY `idx_skill_run_code` (`skill_code`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='内置技能结构化报告运行快照';

-- ----------------------------
-- V2.8：商家 / 商城子系统
-- 说明：本脚本由 SchemaGuard 每次启动执行，因此所有 INSERT 必须幂等。
--      运行库升级（角色、权限、演示商家数据）都靠这里，不能只改 sql/init_data.sql。
-- ----------------------------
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

-- 角色与权限：幂等补齐（id 4 / 14~16）
INSERT INTO `sys_role` (`id`, `role_code`, `role_name`, `description`)
SELECT 4, 'MERCHANT', '商家用户', '商家工作台：商品管理、脱敏需求看板'
WHERE NOT EXISTS (SELECT 1 FROM `sys_role` WHERE `id` = 4);

INSERT INTO `sys_permission` (`id`, `perm_code`, `perm_name`, `perm_type`, `remark`)
SELECT 14, 'merchant:view', '商家资料查看', 'API', '查看本商家资料与商品'
WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = 14);
INSERT INTO `sys_permission` (`id`, `perm_code`, `perm_name`, `perm_type`, `remark`)
SELECT 15, 'product:manage', '商品管理', 'API', '商品增删改查与提交审核'
WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = 15);
INSERT INTO `sys_permission` (`id`, `perm_code`, `perm_name`, `perm_type`, `remark`)
SELECT 16, 'merchant:stats', '商家数据看板', 'API', '查看脱敏需求趋势与向 AI 提问'
WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = 16);

-- MERCHANT 只有 3 个商家权限，绝不发 chat:use（否则能进业主端问答/收藏/大厅）
INSERT IGNORE INTO `sys_role_permission` (`role_id`, `permission_id`)
VALUES (4, 14), (4, 15), (4, 16),
       (3, 14), (3, 15), (3, 16),
       (2, 14), (2, 15), (2, 16);

-- 演示商家与商品：只在空表时插入，保证商城/看板首次打开就有可验收数据
INSERT INTO `merchant` (`id`, `name`, `credit_code`, `category`, `contact_name`, `contact_email`,
                        `intro`, `status`, `audit_by`)
SELECT 1, '筑家建材示范店', 'DEMO91310000MERCHANT01', '防水材料', '王经理', 'demo-merchant@example.com',
       '平台内置演示商家，用于展示商品审核、场景匹配与需求看板链路', 'APPROVED', NULL
WHERE NOT EXISTS (SELECT 1 FROM `merchant` WHERE `id` = 1);

INSERT INTO `product` (`id`, `merchant_id`, `title`, `category`, `spec`, `price_min`, `price_max`,
                       `detail_url`, `description`, `audit_status`, `sale_status`)
SELECT 1, 1, '聚氨酯防水涂料（卫生间专用）', '涂料', '20kg/桶', 268, 398,
       'https://example.com/product/waterproof-coating', '适用于卫生间、厨房地面防水施工，具体适用性请核对设计要求', 'APPROVED', 'ON_SALE'
WHERE NOT EXISTS (SELECT 1 FROM `product` WHERE `id` = 1);
INSERT INTO `product` (`id`, `merchant_id`, `title`, `category`, `spec`, `price_min`, `price_max`,
                       `detail_url`, `description`, `audit_status`, `sale_status`)
SELECT 2, 1, 'SBS 改性沥青防水卷材', '卷材', '1m×10m/卷', 180, 320,
       'https://example.com/product/sbs-membrane', '用于屋面与地下室防水卷材施工，搭接宽度按设计要求核对', 'APPROVED', 'ON_SALE'
WHERE NOT EXISTS (SELECT 1 FROM `product` WHERE `id` = 2);
INSERT INTO `product` (`id`, `merchant_id`, `title`, `category`, `spec`, `price_min`, `price_max`,
                       `detail_url`, `description`, `audit_status`, `sale_status`)
SELECT 3, 1, '低 VOC 内墙乳胶漆', '涂料', '18L/桶', 480, 760,
       'https://example.com/product/low-voc-paint', '内墙涂饰用低 VOC 乳胶漆，检测报告随货提供', 'APPROVED', 'ON_SALE'
WHERE NOT EXISTS (SELECT 1 FROM `product` WHERE `id` = 3);
INSERT INTO `product` (`id`, `merchant_id`, `title`, `category`, `spec`, `price_min`, `price_max`,
                       `detail_url`, `description`, `audit_status`, `sale_status`)
SELECT 4, 1, '防滑地砖（厨卫通用）', '瓷砖', '600×600mm', 68, 128,
       'https://example.com/product/anti-slip-tile', '厨卫地面防滑砖，铺贴做法请结合现场基层条件', 'APPROVED', 'ON_SALE'
WHERE NOT EXISTS (SELECT 1 FROM `product` WHERE `id` = 4);
INSERT INTO `product` (`id`, `merchant_id`, `title`, `category`, `spec`, `price_min`, `price_max`,
                       `detail_url`, `description`, `audit_status`, `sale_status`)
SELECT 5, 1, 'E0 级多层实木板', '板材', '1220×2440×18mm', 220, 360,
       'https://example.com/product/plywood', '柜体与背景墙基层用板材，环保等级以检测报告为准', 'APPROVED', 'ON_SALE'
WHERE NOT EXISTS (SELECT 1 FROM `product` WHERE `id` = 5);
INSERT INTO `product` (`id`, `merchant_id`, `title`, `category`, `spec`, `price_min`, `price_max`,
                       `detail_url`, `description`, `audit_status`, `sale_status`)
SELECT 6, 1, '小户型定制收纳五金套装', '五金', '套装/套', 380, 880,
       'https://example.com/product/storage-hardware', '小户型柜体收纳五金，含铰链、滑轨与拉篮', 'APPROVED', 'ON_SALE'
WHERE NOT EXISTS (SELECT 1 FROM `product` WHERE `id` = 6);

INSERT IGNORE INTO `product_tag` (`id`, `product_id`, `tag_type`, `tag_value`) VALUES
 (1, 1, 'SCENE', '防水'), (2, 1, 'SCENE', '卫生间'), (3, 1, 'MATERIAL', '涂料'),
 (4, 1, 'BUDGET', '≤5万'), (5, 1, 'LAYOUT', '通用户型'), (6, 1, 'STYLE', '通用'),
 (7, 2, 'SCENE', '防水'), (8, 2, 'SCENE', '屋面'), (9, 2, 'MATERIAL', '卷材'),
 (10, 2, 'BUDGET', '≤5万'), (11, 2, 'LAYOUT', '通用户型'), (12, 2, 'STYLE', '通用'),
 (13, 3, 'SCENE', '油漆'), (14, 3, 'MATERIAL', '涂料'), (15, 3, 'BUDGET', '5–15万'),
 (16, 3, 'STYLE', '极简'), (17, 4, 'SCENE', '泥木'), (18, 4, 'SCENE', '卫生间'),
 (19, 4, 'MATERIAL', '瓷砖'), (20, 4, 'BUDGET', '5–15万'), (21, 4, 'LAYOUT', '小户型'),
 (22, 5, 'SCENE', '泥木'), (23, 5, 'MATERIAL', '板材'), (24, 5, 'STYLE', '原木'),
 (25, 5, 'BUDGET', '15–30万'), (26, 6, 'SCENE', '软装'), (27, 6, 'MATERIAL', '五金'),
 (28, 6, 'LAYOUT', '小户型'), (29, 6, 'BUDGET', '≤5万'), (30, 6, 'STYLE', '原木');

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

-- 平台商品演示数据：只在对应 id 不存在时插入，重复启动不产生脏数据
INSERT INTO `platform_product`
(`id`, `platform`, `title`, `category`, `spec`, `price_min`, `price_max`, `image_url`,
 `detail_url`, `search_key`, `description`, `keywords`, `status`)
SELECT 1, '淘宝', '卫生间聚氨酯防水涂料 20kg', '涂料', '20kg/桶 · 双组份', 158, 298, NULL,
       NULL, '卫生间 聚氨酯 防水涂料 20kg', '厨卫地面与墙面防水常用涂料，施工前请核对基层含水率与设计要求',
       '防水 涂料 卫生间 厨房 聚氨酯', 'ON'
WHERE NOT EXISTS (SELECT 1 FROM `platform_product` WHERE `id` = 1);
INSERT INTO `platform_product`
(`id`, `platform`, `title`, `category`, `spec`, `price_min`, `price_max`, `image_url`,
 `detail_url`, `search_key`, `description`, `keywords`, `status`)
SELECT 2, '淘宝', '600×600 厨卫防滑地砖', '瓷砖', '600×600mm · 一箱 3 片', 45, 98, NULL,
       NULL, '600x600 厨卫 防滑地砖', '厨卫地面常用防滑砖，选购时关注防滑等级与吸水率参数',
       '瓷砖 防滑 地砖 卫生间 厨房 泥木', 'ON'
WHERE NOT EXISTS (SELECT 1 FROM `platform_product` WHERE `id` = 2);
INSERT INTO `platform_product`
(`id`, `platform`, `title`, `category`, `spec`, `price_min`, `price_max`, `image_url`,
 `detail_url`, `search_key`, `description`, `keywords`, `status`)
SELECT 3, '淘宝', '低 VOC 内墙乳胶漆 18L', '涂料', '18L/桶 · 哑光白', 399, 699, NULL,
       NULL, '低VOC 内墙乳胶漆 18L', '内墙涂饰用乳胶漆，环保指标以产品检测报告为准',
       '乳胶漆 涂料 墙面 油漆 环保', 'ON'
WHERE NOT EXISTS (SELECT 1 FROM `platform_product` WHERE `id` = 3);
INSERT INTO `platform_product`
(`id`, `platform`, `title`, `category`, `spec`, `price_min`, `price_max`, `image_url`,
 `detail_url`, `search_key`, `description`, `keywords`, `status`)
SELECT 4, '淘宝', '小户型橱柜收纳五金套装', '五金', '铰链 / 滑轨 / 拉篮 套装', 268, 760, NULL,
       NULL, '小户型 橱柜 收纳 五金 套装', '含阻尼铰链、抽屉滑轨与拉篮，适合小户型柜体收纳改造',
       '五金 收纳 橱柜 小户型 软装', 'ON'
WHERE NOT EXISTS (SELECT 1 FROM `platform_product` WHERE `id` = 4);
INSERT INTO `platform_product`
(`id`, `platform`, `title`, `category`, `spec`, `price_min`, `price_max`, `image_url`,
 `detail_url`, `search_key`, `description`, `keywords`, `status`)
SELECT 5, '淘宝', 'SBS 改性沥青防水卷材', '卷材', '1m×10m/卷 · 3mm', 168, 320, NULL,
       NULL, 'SBS 改性沥青 防水卷材', '屋面与地下室常用防水卷材，搭接宽度按设计与产品说明确定',
       '防水 卷材 屋面 地下室 施工', 'ON'
WHERE NOT EXISTS (SELECT 1 FROM `platform_product` WHERE `id` = 5);
INSERT INTO `platform_product`
(`id`, `platform`, `title`, `category`, `spec`, `price_min`, `price_max`, `image_url`,
 `detail_url`, `search_key`, `description`, `keywords`, `status`)
SELECT 6, '天猫', '智能恒温花洒套装', '卫浴', '铜主体 · 恒温阀芯', 599, 1299, NULL,
       NULL, '智能 恒温 花洒 套装', '卫生间淋浴用恒温花洒，安装前需确认冷热水管间距与水压',
       '卫浴 花洒 卫生间 恒温 五金', 'ON'
WHERE NOT EXISTS (SELECT 1 FROM `platform_product` WHERE `id` = 6);
INSERT INTO `platform_product`
(`id`, `platform`, `title`, `category`, `spec`, `price_min`, `price_max`, `image_url`,
 `detail_url`, `search_key`, `description`, `keywords`, `status`)
SELECT 7, '天猫', 'E0 级多层实木板 18mm', '板材', '1220×2440×18mm', 198, 368, NULL,
       NULL, 'E0级 多层实木板 18mm', '柜体与背景墙基层常用板材，环保等级以随货检测报告为准',
       '板材 实木板 柜体 原木 泥木', 'ON'
WHERE NOT EXISTS (SELECT 1 FROM `platform_product` WHERE `id` = 7);
INSERT INTO `platform_product`
(`id`, `platform`, `title`, `category`, `spec`, `price_min`, `price_max`, `image_url`,
 `detail_url`, `search_key`, `description`, `keywords`, `status`)
SELECT 8, '京东', '厨房大吸力抽油烟机', '厨电', '侧吸式 · 20m³/min', 1299, 3299, NULL,
       NULL, '厨房 大吸力 抽油烟机 侧吸', '厨房排烟设备，选购时关注风量、风压与噪音参数',
       '厨房 油烟机 厨电 橱柜', 'ON'
WHERE NOT EXISTS (SELECT 1 FROM `platform_product` WHERE `id` = 8);
INSERT INTO `platform_product`
(`id`, `platform`, `title`, `category`, `spec`, `price_min`, `price_max`, `image_url`,
 `detail_url`, `search_key`, `description`, `keywords`, `status`)
SELECT 9, '京东', 'LED 吸顶灯 客厅简约款', '灯具', 'Φ500mm · 三色调光', 199, 499, NULL,
       NULL, 'LED 吸顶灯 客厅 简约 三色调光', '客厅与卧室通用吸顶灯，安装前确认预留接线与承重',
       '灯具 客厅 卧室 软装 极简', 'ON'
WHERE NOT EXISTS (SELECT 1 FROM `platform_product` WHERE `id` = 9);
INSERT INTO `platform_product`
(`id`, `platform`, `title`, `category`, `spec`, `price_min`, `price_max`, `image_url`,
 `detail_url`, `search_key`, `description`, `keywords`, `status`)
SELECT 10, '京东', '室内门静音门锁套装', '门窗', '含锁体 / 锁芯 / 门吸', 128, 368, NULL,
       NULL, '室内门 静音 门锁 套装', '卧室与书房室内门五金，选购时核对门厚与开向',
       '门窗 门锁 五金 卧室', 'ON'
WHERE NOT EXISTS (SELECT 1 FROM `platform_product` WHERE `id` = 10);
INSERT INTO `platform_product`
(`id`, `platform`, `title`, `category`, `spec`, `price_min`, `price_max`, `image_url`,
 `detail_url`, `search_key`, `description`, `keywords`, `status`)
SELECT 11, '拼多多', '厨房防水防油贴纸', '软装', '5m/卷 · 自粘', 12, 39, NULL,
       NULL, '厨房 防水 防油 贴纸', '灶台与橱柜表面防油污贴纸，属于软装辅材，非防水构造层',
       '厨房 软装 贴纸 防油 预算', 'ON'
WHERE NOT EXISTS (SELECT 1 FROM `platform_product` WHERE `id` = 11);
INSERT INTO `platform_product`
(`id`, `platform`, `title`, `category`, `spec`, `price_min`, `price_max`, `image_url`,
 `detail_url`, `search_key`, `description`, `keywords`, `status`)
SELECT 12, '苏宁', '卫生间智能马桶盖', '卫浴', '即热式 · 通用型', 699, 1899, NULL,
       NULL, '卫生间 智能 马桶盖 即热', '卫生间智能马桶盖，安装前确认马桶尺寸与电源插座位置',
       '卫浴 卫生间 智能 马桶', 'ON'
WHERE NOT EXISTS (SELECT 1 FROM `platform_product` WHERE `id` = 12);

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
