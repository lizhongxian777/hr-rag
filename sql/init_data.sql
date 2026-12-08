-- =====================================================================
--  初始化数据：角色 / 权限 / 角色-权限映射
--  说明：演示账号（admin / kbadmin / owner，密码均为 123456）由后端
--        com.hrrag.config.DataInitializer 在首次启动时用 BCrypt 动态创建，
--        避免在 SQL 里硬编码不可验证的密码哈希。
-- =====================================================================
USE `hr_rag`;

-- 角色 -----------------------------------------------------------------
INSERT INTO `sys_role` (`id`, `role_code`, `role_name`, `description`)
VALUES (1, 'OWNER', '业主用户', 'C 端业主，可提问、查看自己的会话记录'),
       (2, 'KB_ADMIN', '知识库管理员', '负责文档审核、切片管理、爬虫采集与会话审计'),
       (3, 'SUPER_ADMIN', '超级管理员', '拥有全部权限，包含用户与角色管理'),
       (4, 'MERCHANT', '商家用户', '商家工作台：商品管理、脱敏需求看板')
ON DUPLICATE KEY UPDATE `role_name` = VALUES(`role_name`);

-- 权限 -----------------------------------------------------------------
INSERT INTO `sys_permission` (`id`, `perm_code`, `perm_name`, `perm_type`, `remark`)
VALUES (1, 'chat:use', '智能问答', 'API', '发起 RAG 问答'),
       (2, 'session:manage', '本人会话管理', 'API', '查看/删除自己的会话'),
       (3, 'doc:view', '文档查看', 'API', '查看知识库文档列表与详情'),
       (4, 'doc:upload', '文档上传', 'API', '上传家装规范文档'),
       (5, 'doc:review', '文档审核', 'API', '审核待入库文档'),
       (6, 'doc:manage', '文档管理', 'API', '编辑、废弃、删除文档'),
       (7, 'chunk:manage', '切片管理', 'API', '查看/编辑/删除切片'),
       (8, 'vector:manage', '向量库管理', 'API', '重建向量、查看向量状态'),
       (9, 'crawler:manage', '爬虫任务管理', 'API', '创建/启停采集任务'),
       (10, 'crawl:review', '采集资源审核', 'API', '审核临时资源池中的采集内容'),
       (11, 'user:manage', '用户管理', 'API', '用户增删改查、分配角色'),
       (12, 'session:view:all', '全部会话查看', 'API', '后台查询所有用户会话'),
       (13, 'stats:view', '数据统计', 'API', '查看运营看板数据'),
       (14, 'merchant:view', '商家资料查看', 'API', '查看本商家资料与商品'),
       (15, 'product:manage', '商品管理', 'API', '商品增删改查与提交审核'),
       (16, 'merchant:stats', '商家数据看板', 'API', '查看脱敏需求趋势与向 AI 提问')
ON DUPLICATE KEY UPDATE `perm_name` = VALUES(`perm_name`);

-- 角色-权限 ------------------------------------------------------------
DELETE
FROM `sys_role_permission`;
-- 业主：问答 + 本人会话
INSERT INTO `sys_role_permission` (`role_id`, `permission_id`)
VALUES (1, 1), (1, 2);
-- 知识库管理员：除用户管理外的全部业务权限（含商家/商品审核）
INSERT INTO `sys_role_permission` (`role_id`, `permission_id`)
VALUES (2, 1), (2, 2), (2, 3), (2, 4), (2, 5), (2, 6), (2, 7), (2, 8), (2, 9), (2, 10), (2, 12), (2, 13),
       (2, 14), (2, 15), (2, 16);
-- 商家：只有商家子系统的 3 个权限，绝不发 chat:use
INSERT INTO `sys_role_permission` (`role_id`, `permission_id`)
VALUES (4, 14), (4, 15), (4, 16);
-- 超级管理员：全部权限
INSERT INTO `sys_role_permission` (`role_id`, `permission_id`)
SELECT 3, `id`
FROM `sys_permission`;

-- V2.9：平台商品区演示数据（幂等）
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
