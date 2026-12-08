-- =====================================================================
--  基于 RAG 的家装全流程知识库智能问答系统 —— 数据库结构脚本
--  DBMS : MySQL 8.0+
--  字符集: utf8mb4（支持中文与 emoji，避免国标条文中的特殊符号乱码）
--  说明  : 只做逻辑外键约束（以索引 + 应用层校验保证一致性），
--          便于分库/测试数据导入，符合互联网项目常见做法。
-- =====================================================================

CREATE DATABASE IF NOT EXISTS `hr_rag`
    DEFAULT CHARACTER SET utf8mb4
    COLLATE utf8mb4_general_ci;

USE `hr_rag`;

-- ---------------------------------------------------------------------
-- 1. 用户表
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `sys_user`;
CREATE TABLE `sys_user`
(
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '用户主键',
    `username`       VARCHAR(50)  NOT NULL COMMENT '登录账号（唯一）',
    `password`       VARCHAR(100) NOT NULL COMMENT 'BCrypt 加密后的密码',
    `real_name`      VARCHAR(50)  DEFAULT NULL COMMENT '真实姓名/昵称',
    `phone`          VARCHAR(20)  DEFAULT NULL COMMENT '手机号',
    `email`          VARCHAR(100) DEFAULT NULL COMMENT '邮箱',
    `avatar`         VARCHAR(255) DEFAULT NULL COMMENT '头像地址',
    `status`         TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1-启用 0-禁用',
    `pwd_version`    INT          NOT NULL DEFAULT 0 COMMENT '密码版本，改密/找回密码后 +1',
    `merchant_id`    BIGINT       DEFAULT NULL COMMENT '所属商家 ID（MERCHANT 角色必填）',
    `remark`         VARCHAR(255) DEFAULT NULL COMMENT '备注',
    `last_login_time` DATETIME    DEFAULT NULL COMMENT '最近登录时间',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`        TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-正常 1-已删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_username` (`username`),
    KEY `idx_status` (`status`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='系统用户表（业主 / 知识库管理员 / 超级管理员）';

-- ---------------------------------------------------------------------
-- 2. 角色表（RBAC）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `sys_role`;
CREATE TABLE `sys_role`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '角色主键',
    `role_code`   VARCHAR(50) NOT NULL COMMENT '角色编码：OWNER/KB_ADMIN/SUPER_ADMIN',
    `role_name`   VARCHAR(50) NOT NULL COMMENT '角色名称',
    `description` VARCHAR(255) DEFAULT NULL COMMENT '角色描述',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_role_code` (`role_code`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='角色表';

-- ---------------------------------------------------------------------
-- 3. 权限表（细粒度操作权限，与 @PreAuthorize 的 authority 对应）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `sys_permission`;
CREATE TABLE `sys_permission`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '权限主键',
    `perm_code`   VARCHAR(64) NOT NULL COMMENT '权限编码，如 doc:review',
    `perm_name`   VARCHAR(64) NOT NULL COMMENT '权限名称',
    `perm_type`   VARCHAR(20) NOT NULL DEFAULT 'API' COMMENT '类型：API/MENU',
    `remark`      VARCHAR(255) DEFAULT NULL COMMENT '说明',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_perm_code` (`perm_code`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='权限表';

-- ---------------------------------------------------------------------
-- 4/5. 用户-角色、角色-权限 关联表（多对多）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `sys_user_role`;
CREATE TABLE `sys_user_role`
(
    `user_id` BIGINT NOT NULL COMMENT '用户主键',
    `role_id` BIGINT NOT NULL COMMENT '角色主键',
    PRIMARY KEY (`user_id`, `role_id`),
    KEY `idx_role_id` (`role_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='用户-角色关联表';

DROP TABLE IF EXISTS `sys_role_permission`;
CREATE TABLE `sys_role_permission`
(
    `role_id`       BIGINT NOT NULL COMMENT '角色主键',
    `permission_id` BIGINT NOT NULL COMMENT '权限主键',
    PRIMARY KEY (`role_id`, `permission_id`),
    KEY `idx_perm_id` (`permission_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='角色-权限关联表';

-- ---------------------------------------------------------------------
-- 6. 知识库文档表
--    文档生命周期：PENDING_REVIEW(待审核) -> PARSING(解析中) -> PARSED(已切片)
--                  -> INDEXED(已入库/已向量化) ；任意阶段可 -> DISCARDED(废弃)
--    爬虫来源文档额外经过 crawl_resource 的人工合规审核后才生成本表记录
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `kb_document`;
CREATE TABLE `kb_document`
(
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '文档主键',
    `title`          VARCHAR(255) NOT NULL COMMENT '文档标题',
    `doc_no`         VARCHAR(100) DEFAULT NULL COMMENT '标准编号，如 GB 50327-2001',
    `category`       VARCHAR(64)  DEFAULT NULL COMMENT '分类：水电/泥瓦/木工/油漆/验收/材料',
    `source_type`    VARCHAR(20)  NOT NULL DEFAULT 'UPLOAD' COMMENT '来源：UPLOAD-人工上传 CRAWL-爬虫采集',
    `source_url`     VARCHAR(1000) DEFAULT NULL COMMENT '原始网页地址（爬虫来源）',
    `file_name`      VARCHAR(255) DEFAULT NULL COMMENT '原始文件名',
    `file_path`      VARCHAR(500) DEFAULT NULL COMMENT '服务器落盘路径',
    `file_type`      VARCHAR(20)  DEFAULT NULL COMMENT '文件类型：pdf/docx/txt/html/md',
    `file_size`      BIGINT       DEFAULT 0 COMMENT '文件字节数',
    `status`         VARCHAR(20)  NOT NULL DEFAULT 'PENDING_REVIEW' COMMENT '状态：PENDING_REVIEW/PARSING/PARSED/INDEXED/DISCARDED/REJECTED',
    `chunk_count`    INT          NOT NULL DEFAULT 0 COMMENT '切片数量',
    `char_count`     INT          NOT NULL DEFAULT 0 COMMENT '清洗后正文字符数',
    `uploader_id`    BIGINT       DEFAULT NULL COMMENT '上传人/创建人',
    `uploader_name`  VARCHAR(50)  DEFAULT NULL COMMENT '上传人名称（冗余，便于列表展示）',
    `reviewer_id`    BIGINT       DEFAULT NULL COMMENT '审核人',
    `review_time`    DATETIME     DEFAULT NULL COMMENT '审核时间',
    `review_remark`  VARCHAR(500) DEFAULT NULL COMMENT '审核意见',
    `error_msg`      VARCHAR(500) DEFAULT NULL COMMENT '解析/向量化失败原因',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_status` (`status`),
    KEY `idx_source_type` (`source_type`),
    KEY `idx_category` (`category`),
    KEY `idx_create_time` (`create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='知识库文档表';

-- ---------------------------------------------------------------------
-- 7. 文档切片表（RAG 的最小检索单元，与 Qdrant 中的 point 一一对应）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `kb_chunk`;
CREATE TABLE `kb_chunk`
(
    `id`              BIGINT   NOT NULL AUTO_INCREMENT COMMENT '切片主键（同时作为 Qdrant point id）',
    `doc_id`          BIGINT   NOT NULL COMMENT '所属文档',
    `chunk_index`     INT      NOT NULL DEFAULT 0 COMMENT '切片在文档中的序号',
    `content`         TEXT     NOT NULL COMMENT '切片正文',
    `char_count`      INT      NOT NULL DEFAULT 0 COMMENT '字符数',
    `qdrant_point_id` VARCHAR(64) DEFAULT NULL COMMENT 'Qdrant 中的 point id（UUID 字符串）',
    `embedding_status` TINYINT NOT NULL DEFAULT 0 COMMENT '向量化状态：0-未向量化 1-已向量化 2-失败',
    `enabled`         TINYINT  NOT NULL DEFAULT 1 COMMENT '是否参与检索：1-启用 0-禁用',
    `create_time`     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_doc_id` (`doc_id`),
    KEY `idx_doc_index` (`doc_id`, `chunk_index`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='知识库切片表';

-- ---------------------------------------------------------------------
-- 8. 爬虫任务表
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `crawl_task`;
CREATE TABLE `crawl_task`
(
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '任务主键',
    `task_name`     VARCHAR(120) NOT NULL COMMENT '任务名称',
    `seed_url`      VARCHAR(1000) NOT NULL COMMENT '种子 URL',
    `allow_domain`  VARCHAR(120) DEFAULT NULL COMMENT '限定域名（为空则取种子 URL 的域名）',
    `url_pattern`   VARCHAR(255) DEFAULT NULL COMMENT 'URL 关键词过滤，如 规范/标准/GB',
    `category`      VARCHAR(64)  DEFAULT NULL COMMENT '采集分类',
    `storage_dir`   VARCHAR(200) DEFAULT NULL COMMENT '本任务文件子目录（相对 app.storage.root，空=按默认规则生成）',
    `cron_expr`     VARCHAR(60)  DEFAULT NULL COMMENT '定时表达式（预留，空=仅手动触发）',
    `current_url`   VARCHAR(1000) DEFAULT NULL COMMENT '当前正在抓取的 URL，供进度面板展示',
    `max_pages`     INT          NOT NULL DEFAULT 20 COMMENT '最大抓取页数',
    `rate_limit_ms` INT          NOT NULL DEFAULT 2000 COMMENT '单域名请求间隔（毫秒，防高频）',
    `status`        VARCHAR(20)  NOT NULL DEFAULT 'CREATED' COMMENT '状态：CREATED/RUNNING/FINISHED/STOPPED/FAILED',
    `fetched_count` INT          NOT NULL DEFAULT 0 COMMENT '已抓取页面数',
    `saved_count`   INT          NOT NULL DEFAULT 0 COMMENT '写入临时资源池条数',
    `fail_count`    INT          NOT NULL DEFAULT 0 COMMENT '失败数',
    `skipped_count` INT          NOT NULL DEFAULT 0 COMMENT '跳过数（正文过短/内容重复/robots 禁止/文件类型不符）',
    `creator_id`    BIGINT       DEFAULT NULL COMMENT '创建人',
    `start_time`    DATETIME     DEFAULT NULL COMMENT '开始时间',
    `end_time`      DATETIME     DEFAULT NULL COMMENT '结束时间',
    `error_msg`     VARCHAR(500) DEFAULT NULL COMMENT '异常信息',
    `create_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_status` (`status`),
    KEY `idx_create_time` (`create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='爬虫采集任务表';

-- ---------------------------------------------------------------------
-- 9. 爬虫临时资源池（禁止自动入库，必须人工审核）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `crawl_resource`;
CREATE TABLE `crawl_resource`
(
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '资源主键',
    `task_id`        BIGINT       NOT NULL COMMENT '所属任务',
    `title`          VARCHAR(500) DEFAULT NULL COMMENT '页面/文件标题',
    `source_url`     VARCHAR(1000) NOT NULL COMMENT '来源地址',
    `file_type`      VARCHAR(20)  DEFAULT 'html' COMMENT 'html/pdf/txt',
    `file_path`      VARCHAR(500) DEFAULT NULL COMMENT '原始文件落盘路径（PDF 等）',
    `content_text`   LONGTEXT     COMMENT '抽取出的正文（待审核内容）',
    `content_hash`   VARCHAR(64)  DEFAULT NULL COMMENT '正文 SHA-256，用于去重',
    `content_length` INT          NOT NULL DEFAULT 0 COMMENT '正文字符数',
    `status`         VARCHAR(20)  NOT NULL DEFAULT 'PENDING' COMMENT '状态：PENDING-待审核 APPROVED-通过 REJECTED-驳回 IMPORTED-已生成文档',
    `reviewer_id`    BIGINT       DEFAULT NULL COMMENT '审核人',
    `review_remark`  VARCHAR(500) DEFAULT NULL COMMENT '审核意见（合规性说明）',
    `review_time`    DATETIME     DEFAULT NULL COMMENT '审核时间',
    `doc_id`         BIGINT       DEFAULT NULL COMMENT '审核通过后生成的知识库文档 ID',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_task_hash` (`task_id`, `content_hash`),
    KEY `idx_status` (`status`),
    KEY `idx_task_id` (`task_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='爬虫临时资源池（人工审核前置）';

-- ---------------------------------------------------------------------
-- 10. 会话表
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `chat_session`;
CREATE TABLE `chat_session`
(
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '会话主键',
    `user_id`       BIGINT       NOT NULL COMMENT '所属用户',
    `title`         VARCHAR(120) NOT NULL DEFAULT '新的咨询' COMMENT '会话标题（取首问前 30 字）',
    `message_count` INT          NOT NULL DEFAULT 0 COMMENT '消息条数',
    `last_time`     DATETIME     DEFAULT NULL COMMENT '最后活跃时间',
    `create_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_time` (`user_id`, `last_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='问答会话表';

-- ---------------------------------------------------------------------
-- 11. 消息表
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `chat_message`;
CREATE TABLE `chat_message`
(
    `id`                BIGINT      NOT NULL AUTO_INCREMENT COMMENT '消息主键',
    `session_id`        BIGINT      NOT NULL COMMENT '所属会话',
    `user_id`           BIGINT      NOT NULL COMMENT '所属用户',
    `role`              VARCHAR(20) NOT NULL COMMENT '角色：user/assistant',
    `content`           LONGTEXT    NOT NULL COMMENT '消息内容',
    `model`             VARCHAR(64) DEFAULT NULL COMMENT '生成所用模型',
    `prompt_tokens`     INT         DEFAULT 0 COMMENT '提示词 token 数',
    `completion_tokens` INT         DEFAULT 0 COMMENT '生成 token 数',
    `latency_ms`        BIGINT      DEFAULT 0 COMMENT '端到端耗时（毫秒）',
    `suggestions`       VARCHAR(600) DEFAULT NULL COMMENT '追问建议（JSON 数组，仅 assistant 消息）',
    `recall_json`       TEXT        DEFAULT NULL COMMENT '召回明细快照（JSON：chunkId/来源/分数/阶段）',
    `no_hit`            TINYINT     NOT NULL DEFAULT 0 COMMENT '是否零命中（1=未检索到依据，未调用大模型）',
    `create_time`       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_session` (`session_id`, `id`),
    KEY `idx_user` (`user_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='问答消息表';

-- ---------------------------------------------------------------------
-- 12. 回答溯源表（回答 -> 引用切片，支撑"原文可查"）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `chat_message_source`;
CREATE TABLE `chat_message_source`
(
    `id`         BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `message_id` BIGINT        NOT NULL COMMENT '回答消息 ID',
    `chunk_id`   BIGINT        DEFAULT NULL COMMENT '引用切片 ID',
    `doc_id`     BIGINT        DEFAULT NULL COMMENT '来源文档 ID',
    `doc_title`  VARCHAR(255)  DEFAULT NULL COMMENT '文档标题（冗余快照）',
    `doc_no`     VARCHAR(100)  DEFAULT NULL COMMENT '标准编号（冗余快照）',
    `snippet`    TEXT          COMMENT '引用原文片段（快照，切片后续被修改也不影响历史）',
    `score`      DECIMAL(10, 6) DEFAULT 0 COMMENT '重排/融合得分',
    `rank_no`    INT           NOT NULL DEFAULT 1 COMMENT '引用序号，对应答案中的 [n]',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_message` (`message_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='回答溯源表';

-- ---------------------------------------------------------------------
-- 13. 后台操作审计日志（审核、删除等敏感动作留痕，答辩加分项）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `sys_operation_log`;
CREATE TABLE `sys_operation_log`
(
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`     BIGINT       DEFAULT NULL COMMENT '操作人',
    `username`    VARCHAR(50)  DEFAULT NULL COMMENT '操作人账号',
    `module`      VARCHAR(64)  DEFAULT NULL COMMENT '模块',
    `action`      VARCHAR(64)  DEFAULT NULL COMMENT '动作',
    `target_id`   VARCHAR(64)  DEFAULT NULL COMMENT '目标对象 ID',
    `detail`      VARCHAR(1000) DEFAULT NULL COMMENT '详情',
    `ip`          VARCHAR(64)  DEFAULT NULL COMMENT '客户端 IP',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '操作时间',
    PRIMARY KEY (`id`),
    KEY `idx_create_time` (`create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='后台操作日志表';

-- =====================================================================
--  V2.0 新增：系统配置 / 爬虫页面明细 / 个人收藏 / 问答大厅
--  （与 migration_v2.sql 保持一致；全新部署执行本文件即可，无需再跑迁移）
-- =====================================================================

-- ---------------------------------------------------------------------
-- 14. 系统配置（键值对，超管可改；目前用于全局存储根目录）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `sys_config`;
CREATE TABLE `sys_config`
(
    `config_key`  VARCHAR(80)  NOT NULL COMMENT '配置键，如 storage.root',
    `config_value` VARCHAR(500) DEFAULT NULL COMMENT '配置值',
    `description` VARCHAR(200) DEFAULT NULL COMMENT '说明',
    `update_by`   BIGINT       DEFAULT NULL COMMENT '最后修改人',
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
    PRIMARY KEY (`config_key`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='系统配置';

INSERT INTO `sys_config` (`config_key`, `config_value`, `description`)
VALUES ('storage.root', NULL, '文件存储根目录（绝对路径；为空则使用 application.yml 的 app.storage.root）');

-- ---------------------------------------------------------------------
-- 15. 爬虫页面级抓取明细（回答"爬了哪些、为什么跳过、文件放在哪"）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `crawl_page`;
CREATE TABLE `crawl_page`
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
    `file_path`    VARCHAR(500)  DEFAULT NULL COMMENT '落地文件（相对存储根目录）',
    `file_size`    BIGINT        DEFAULT NULL COMMENT '文件字节数',
    `duration_ms`  INT           DEFAULT NULL COMMENT '单页耗时（毫秒）',
    `create_time`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_task_url` (`task_id`, `url_hash`),
    KEY `idx_task_result` (`task_id`, `result`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='爬虫页面级抓取明细';

-- ---------------------------------------------------------------------
-- 16. 个人收藏：收藏夹 + 收藏条目（半快照）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `favorite_folder`;
CREATE TABLE `favorite_folder`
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

DROP TABLE IF EXISTS `user_favorite`;
CREATE TABLE `user_favorite`
(
    `id`           BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`      BIGINT        NOT NULL COMMENT '收藏人',
    `folder_id`    BIGINT        DEFAULT NULL COMMENT '所属收藏夹，空=未分类',
    `target_type`  VARCHAR(20)   NOT NULL COMMENT 'MESSAGE/SESSION/CHUNK/HALL',
    `target_id`    BIGINT        NOT NULL COMMENT '目标主键（按 target_type 解释）',
    `session_id`   BIGINT        DEFAULT NULL COMMENT '冗余：原会话，用于"查看原对话"',
    `message_id`   BIGINT        DEFAULT NULL COMMENT '冗余：原消息，用于定位到具体回答',
    `title`        VARCHAR(200)  NOT NULL COMMENT '快照：标题',
    `excerpt`      VARCHAR(2000) NOT NULL COMMENT '快照：正文（超长截断）',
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

-- ---------------------------------------------------------------------
-- 17. 问答大厅：策展式公开问答 + 点赞 + 举报
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `hall_post`;
CREATE TABLE `hall_post`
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

DROP TABLE IF EXISTS `hall_like`;
CREATE TABLE `hall_like`
(
    `id`          BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
    `post_id`     BIGINT   NOT NULL COMMENT '问答 ID',
    `user_id`     BIGINT   NOT NULL COMMENT '点赞人',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '点赞时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_post_user` (`post_id`, `user_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='大厅点赞';

DROP TABLE IF EXISTS `hall_report`;
CREATE TABLE `hall_report`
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
-- V2.7：内置技能结构化报告运行快照
-- -----------------------------------------------------------------------------
DROP TABLE IF EXISTS `skill_run`;
CREATE TABLE `skill_run`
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
-- V2.8：商家 / 商城子系统（与 db/ensure-v2.sql 保持同一份定义）
-- ---------------------------------------------------------------------

DROP TABLE IF EXISTS `merchant`;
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

DROP TABLE IF EXISTS `merchant_audit_log`;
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

DROP TABLE IF EXISTS `product`;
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

DROP TABLE IF EXISTS `product_tag`;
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

DROP TABLE IF EXISTS `product_click`;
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

DROP TABLE IF EXISTS `demand_signal`;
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

DROP TABLE IF EXISTS `merchant_insight_log`;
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
