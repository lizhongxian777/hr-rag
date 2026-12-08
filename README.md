# 基于 RAG 的家装全流程知识库智能问答系统

> 软件工程本科毕业设计 · 版本 **V2.9.2**
> 后端 Spring Boot 3.4.5 + Spring AI 1.0.0 · 前端 Vue 3 + Vite 5 + Element Plus
> 生成模型 DeepSeek `deepseek-chat` · 向量 BGE-M3（1024 维）· 重排 bge-reranker-v2-m3
> 检索 BM25 + 向量 + RRF 融合 + CrossEncoder 重排 + 语义缓存

---

## 一、项目解决什么问题

业主装修时会问"防水要做多高""闭水试验多久""承重墙能不能开槽"这类**强规范约束**的问题。直接问通用大模型有两个致命问题：

1. **幻觉**：编造不存在的标准号、条文号和数值；
2. **不可溯源**：答对了也无法核对原文，不敢据此约束施工方。

本系统用 RAG 把回答锚定在**经人工审核的家装国标与施工规范**上：

- 检索不到依据时**不调用大模型**，直接固定拒答；
- 每条回答标注 `[1][2]` 编号，前端可展开查看**国标原文片段 + 文档名称 + 标准号**；
- 所有采集内容（上传 / 爬虫）必须经管理员**人工复核**才进入解析与向量化流程；
- 在问答之外补全交易闭环：双区域商城、站内商品详情、业主↔商家一对一私聊、商家需求趋势看板。

## 二、技术栈

| 层次 | 选型 | 在哪里用 |
| --- | --- | --- |
| 后端 | Spring Boot 3.4.5 / JDK 17 / Maven | 16 个 Controller 提供 REST + SSE |
| AI 编排 | Spring AI 1.0.0（OpenAI 兼容协议） | `ChatClient` 统一调用大模型 |
| 生成模型 | DeepSeek `deepseek-chat`（local profile） | 问答生成、查询改写、AI 爬虫规划与评估、经营洞察 |
| 向量模型 | 硅基流动 `BAAI/bge-m3`，1024 维 | 文档切片与问题向量化、语义缓存 |
| 重排模型 | 硅基流动 `bge-reranker-v2-m3` | 召回后交叉编码重排，不可用时自动降级 |
| 关系库 | MySQL 8.0 + MyBatis-Plus | 35 张表：用户权限、文档、会话、商品、私聊、统计 |
| 向量库 | Qdrant REST 协议；本机用自研 `qdrant_lite.py` | 余弦距离，payload 携带溯源字段，JSON 持久化 |
| 关键词检索 | 自研内存 BM25（中文 bigram 分词） | 与向量召回经 RRF 融合 |
| 前端 | Vue 3 + Vite 5 + Element Plus + Pinia + Vue Router + ECharts | 业主端 / 管理后台 / 商家端三套界面 |
| 鉴权 | JWT + RBAC（5 张权限表） | 四种角色：OWNER / KB_ADMIN / SUPER_ADMIN / MERCHANT |
| 文档解析 | PDFBox / POI / Jsoup | PDF、Word、HTML 正文抽取，480/80 切片 |
| 流式输出 | SSE（`sources / delta / skill / products / done / error`） | 先出溯源、再逐 token 上屏 |
| 运维脚本 | `start.bat` / `stop.bat` / Python 验收脚本 | 一键启停、冒烟与 UI 校验 |

## 三、目录结构

```text
hr-rag/
├── README.md                        # 本文件
├── start.bat / stop.bat             # Windows 一键启动 / 停止（stop.bat /dryrun 可预演）
├── sql/
│   ├── schema.sql                   # 基础 DDL（含 V2.9 增量）
│   ├── init_data.sql                # 角色权限 + 演示数据（幂等）
│   ├── migration_v2.sql             # V2 升级脚本
│   └── (resources/db/ensure-v2.sql) # 启动时由 SchemaGuard 幂等执行
├── docs/
│   ├── 01~11                        # 架构、接口、部署、测试、优化、需求等
│   ├── 12-Windows本机完整启动指南.md
│   ├── 13-第三方接手部署指南.md       # 别人拿到源码包照着做
│   └── 14-项目目录与功能实现说明.md   # 板块 → 代码定位
├── backend/
│   ├── application-local.yml.example # 脱敏配置模板（复制后填自己的 Key）
│   ├── pom.xml
│   └── src/main/java/com/hrrag/
│       ├── common/ config/ security/ # 统一响应、安全配置、JWT 过滤器
│       ├── entity/ 31 个 · mapper/   # MyBatis-Plus 数据访问
│       ├── service/ 29 个            # 含 document/ 与 crawler/ 子包
│       ├── rag/                      # ★ BM25、Qdrant、Embedding、Rerank、RRF、缓存、联网搜索
│       ├── controller/ 16 个         # 认证/问答/文档/爬虫/商城/私聊/商家/系统…全部入口
│       └── resources/
│           ├── application.yml       # 默认配置（dev）
│           ├── db/ensure-v2.sql      # 启动幂等补表/补数据
│           └── prompts/qa-system.st  # 防幻觉系统提示词
├── frontend/
│   ├── public/products/*.svg         # 18 张本地商品主图（无外链依赖）
│   └── src/
│       ├── api/index.js              # 接口统一出口（askStream 用 fetch 解析 SSE）
│       ├── utils/product.js          # openProduct 分流 EXTERNAL/INTERNAL、图片兜底
│       ├── router/index.js           # /mall/product/:id、/messages、/merchant/messages…
│       ├── views/                    # 业主端 10 个页面
│       ├── views/admin/              # 管理后台 10 个页面
│       └── views/merchant/           # 商家端 4 个页面
└── scripts/
    ├── qdrant_lite.py                # 纯标准库实现 Qdrant 7 个 REST 端点
    ├── smoke_v29.py / ui_check_v29.py / ui_check_v292.py
    └── run_eval.py / eval_set.json   # RAG 效果评测
```

## 四、快速启动（Windows 本机，推荐）

### 方式 A：一键启动

1. 安装 JDK 17+、Node 18+、Python 3+、Maven、MySQL 8，并确认 `java -version`、`node -v`、`python --version`、`mvn -v` 能回显。
2. MySQL 建库：`mysql -uroot -p --default-character-set=utf8mb4 < sql/schema.sql`，再导 `sql/init_data.sql`（一次即可）。
3. 复制 `backend/application-local.yml.example` 为 `backend/application-local.yml`，填入 DeepSeek Key 与硅基流动 Key（同方案填同一个即可）。
4. 双击根目录 **`start.bat`**，看到 `=== Done ===` 后打开 <http://localhost:5173/#/login>。
5. 停止双击 **`stop.bat`**（`stop.bat /dryrun` 只预演不杀进程；MySQL 按设计保持运行）。

`start.bat` 会依次拉起 Qdrant Lite(6333) → 后端(8080) → 前端(5173)，缺 jar / 缺 node_modules 时自动构建，并检测端口冲突。**后端必须在 `backend` 目录下以 `--spring.profiles.active=local` 启动**，否则读不到模型配置，能登录但问答会失败。

### 方式 B：手动启动（Linux / 服务器）

```bash
# 前端：构建静态资源
cd frontend && npm ci && npm run build

# 后端：构建 jar
cd ../backend && mvn -q -DskipTests clean package

# 启动（配置用环境变量外置）
java -jar target/hr-rag-backend.jar --spring.profiles.active=local \
  --spring.config.additional-location=file:/opt/hr-rag/config/
```

生产环境要点见 `docs/03` 第 15 节与 `docs/13`：Nginx 只暴露 443、反代 `/api` 与 SSE（180s 超时）、关闭 Swagger、密钥走环境变量、用官方 Qdrant 替代 Lite 并调用 `POST /api/documents/vector/rebuild` 重建向量。

### 演示账号

首次启动由 `DataInitializer` 自动创建，密码均为 `123456`；登录页点击账号标签可一键填充，`merchant` 有蓝色按钮直接进商家端。

| 账号 | 角色 | 能做什么 |
| --- | --- | --- |
| `owner` | 业主 | RAG 问答、溯源、房屋档案、收藏、社区、商城、私聊 |
| `kbadmin` | 知识库管理员 | 文档审核、切片管理、AI/传统爬虫、采集审核、会话审计 |
| `admin` | 超级管理员 | 上述全部 + 用户管理 + 系统组件探测 |
| `merchant` | 入驻商家 | 自己的商品 CRUD、需求看板、业主私聊 |

健康检查：<http://localhost:8080/api/health>；组件自检：<http://localhost:8080/api/system/components>；接口文档：本地可访问 Swagger（生产关闭）。

## 五、核心链路

### 1. 文档 → 可检索知识

```text
上传 PDF/Word/网页  ─┐
AI/传统爬虫抓取（限速+robots）─┴→ 临时资源池（PENDING，禁止自动入库）
   → 管理员人工审核 → 解析 → 清洗 → 480/80 切片
   → BGE-M3 向量化 → Qdrant + BM25 索引 → 状态 INDEXED
```

### 2. 提问 → 答案（SSE 流式）

```text
① 前端 fetch POST /api/chat/ask/stream（带 JWT）
② 校验会话归属 → 用户提问落库
③ 语义缓存（相似度≥0.93 / 6h，命中则直接 done）
④ 查询改写 → BM25 Top20 + 向量 Top20 → RRF(k=60) 融合 → 重排
⑤ 相关度闸门：最高分 <0.2 直接拒答；否则保留 ≤5 条并编号 [1]~[5]
⑥ 拼 6000 字上限的 Prompt（参考资料 + 近3轮历史 + 房屋档案 + 问题）
   → DeepSeek 流式生成 → delta 逐帧上屏
⑦ CitationSanitizer 清理越界引用 → 落库 4 张表 → done 事件回传全文
```

**降级策略**：向量库挂 → 纯 BM25；重排挂 → 沿用 RRF 顺序；改写失败 → 用原问题；模型超时 → `error` 事件。任何一环异常都不会整体 500。

**三种模式**：标准 RAG、无命中拒答、`mode=hot` 联网热点模式（LLM 生成搜索词 → 多引擎搜索 → 抓 top5 网页 → LLM 汇总，溯源为网页链接）。

### 3. AI 智能爬虫

管理员只填"想要什么"（如"找最新住宅装修验收规范全文"），`SmartCrawlerService` 用 DeepSeek 做三件事：**规划**（输出 2~3 条中文查询词 + 分类 JSON）、**评估**（正文前 1500 字打 0~10 分，`≥6` 才入池，同时生成规范标题）、**产出标题**。搜索层按搜狗 → DuckDuckGo → Bing → cn.bing 降级，按域名限速 ≥1s，正文 SHA-256 去重，结果永远是 `PENDING`，必须人工审核才进知识库。入口 `POST /api/crawler/smart`，异步执行并回写进度。

### 4. 双区域商城与私聊

- `platform_product`：12 条平台商品，带来源与外跳 URL，`openProduct()` 按 `EXTERNAL/INTERNAL` 分流；
- `product`：商家自有商品，双状态（审核 + 上架），可新增/编辑名称、介绍、基础信息、跳转 URL；
- `dm_conversation` 以 `(owner_id, merchant_id)` 唯一键保证一对一，`start` 幂等复用；`dm_message` 分列未读计数，前端 3 秒轮询；
- 商家 ID 一律从登录态取，跨商家操作返回 403。

## 六、数据放在哪里（四层分工）

| 存储 | 内容 | 位置 |
| --- | --- | --- |
| MySQL | 35 张业务表：用户权限、文档、会话、溯源、商品、私聊、统计 | 数据库 `hr_rag` |
| Qdrant | `hr_rag_chunks` 926 个点（1024 维）+ `qa_cache` 语义缓存 | 本机 `backend/data/qdrant_lite.json`（14 MB）或服务器 Qdrant |
| 磁盘 | 上传的 PDF/Word 原件、爬虫正文快照 | `backend/data/files/` |
| 内存 | BM25 倒排索引、语义缓存热数据 | JVM 进程内，重启重建 |

`kb_chunk` 表**没有向量列**，只有 `qdrant_point_id` 与 `embedding_status` 指向向量库。当前 2179 条切片中 926 条已向量化且启用，与 Qdrant 点数严格对齐。换 embedding 模型必须整体重建 collection（新建灌完再切），不能原地改。

## 七、验收与测试

```bash
python scripts/smoke_v29.py                 # 接口冒烟 59/59
python scripts/ui_check_v29.py              # UI 校验 12/12
cd backend && mvn test                      # 单元测试 28/28
cd frontend && npm run build                # 前端构建
python scripts/run_eval.py                  # RAG 效果评测（eval_set.json）
```

## 八、安全与合规

- 真实密钥只放在 `backend/application-local.yml`（已被 `.gitignore` 排除）或环境变量中，**绝不提交仓库**；
- BCrypt 加盐密码 + JWT 无状态鉴权 + RBAC 方法级校验，越权返回 403；会话按用户隔离；
- 爬虫仅用于学习研究，内置 robots 校验、单域限速、页数上限，采集结果一律人工终审；
- 回答只依据审核通过的规范条文，资料不足时明确说明"知识库未收录"；
- 生产部署需关闭 Swagger、限制 CORS 域名、防火墙只开 80/443、数据库与向量库只监听内网。

## 九、文档索引

| 文档 | 内容 |
| --- | --- |
| `docs/01` 系统架构与数据库设计 | 架构图、时序图、ER、表字典 |
| `docs/02` 接口文档 | 全部 REST 接口 + 附录 E（V2.9 商城/私聊） |
| `docs/03` 部署说明 | 环境、部署、排错、V2.9 升级 |
| `docs/04` 测试方案 | 功能/接口/性能/安全 + RAG 评测 |
| `docs/07` 消融实验报告 | 混合检索各模块贡献 |
| `docs/11` 功能增强需求清单 | 技能规划与外部数据源（含 MCP 预留） |
| `docs/12` Windows 本机完整启动指南 | 本机从零启动与停止 |
| `docs/13` 第三方接手部署指南 | 别人拿到源码包怎么配、怎么建库 |
| `docs/14` 项目目录与功能实现说明 | 板块 → 文件定位、三条答辩链路 |
