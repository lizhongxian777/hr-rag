# 12 · Windows 本机完整启动指南（V2.9.2 现行版）

> 适用：本机已经 clone / 解压好 `hr-rag` 项目，想在 Windows 上**从零或每次开机**把整套系统完整跑起来。
> 本机现行方案**不需要 Docker、不需要 Xinference、不需要 GPU**：向量库是纯 Python 的 Qdrant Lite，向量 / 重排 / 生成全部走云端 API。
> `docs/03` 第 3、4 节的 Docker + Xinference 是早期方案，README 里写的 Qwen 是初版选型，**都以本文档为准**。

---

## 0. 一分钟速览

四个服务，必须按依赖顺序起来：

| 顺序 | 服务 | 端口 | 怎么起 | 数据 |
| --- | --- | --- | --- | --- |
| ① | MySQL 8 | 3306 | Windows 服务 `MySQL80`（已设自动启动，通常不用管） | `hr_rag` 库，35 张表 |
| ② | Qdrant Lite | 6333 | `python scripts/qdrant_lite.py 6333` | `backend/data/qdrant_lite.json`（**别删**） |
| ③ | 后端 Spring Boot | 8080 | `cd backend` → `java -jar target\hr-rag-backend.jar --spring.profiles.active=local --server.port=8080` | — |
| ④ | 前端 Vite | 5173 | `cd frontend` → `npm run dev` | `/api` 自动代理到 8080 |

访问：<http://localhost:5173/#/login> ｜ 健康检查：<http://localhost:8080/api/health>

**两个最容易踩的坑（务必记住）**

1. **必须带 `--spring.profiles.active=local`**：`application.yml` 里默认 `spring.profiles.active: dev`，不显式指定就读不到模型配置，问答会降级 / 报错。
2. **必须在 `backend\` 目录下执行 `java -jar`**：jar 里只打包了 `application.yml`，真正含模型与数据库配置的 `application-local.yml` 是放在 `backend\` 根目录的外部文件，Spring Boot 只从**当前工作目录**加载它。在 `hr-rag\` 根目录启动会静默丢配置。

---

## 1. 环境要求（本机实测）

| 组件 | 要求 | 本机实测 |
| --- | --- | --- |
| JDK | 17+（pom 编译目标 17） | 22.0.1 |
| Maven | 3.8+ | 已装，`mvn` 在 PATH |
| Node.js | 18+ | 22.22.2 / npm 10.9.7 |
| Python | 3.8+，只用标准库，**不用 pip install** | 3.12（`python` 在 PATH） |
| MySQL | 8.0+，Windows 服务 `MySQL80` | 8.0，Running / Automatic |
| 浏览器 | Edge / Chrome | — |

模型密钥与数据库连接写在 **`backend/application-local.yml`**（本机已配置好，请勿外传、勿移动）。该文件不在 jar 内，这就是上面第 2 条坑的由来。

---

## 2. 首次初始化（**只在空库 / 全新机器做一次**）

### 2.1 确认 MySQL 在跑

```bat
sc query MySQL80
:: 若 STATE 不是 RUNNING（需管理员权限的 CMD）：
net start MySQL80
```

### 2.2 导入基础库（**已有数据的库请跳过，别重复导**）

```bat
cd /d C:\Users\13649\WorkBuddy\2026-11-08-11-11-10\hr-rag
mysql -uroot -p --default-character-set=utf8mb4 < sql\schema.sql
mysql -uroot -p --default-character-set=utf8mb4 < sql\init_data.sql
```

> `-p` 后面不写密码，回车后交互式输入，避免明文留在命令历史。
> `--default-character-set=utf8mb4` **不能省**，否则中文默认值会报 `Invalid default value` / `1366`。
> V2.x 的表（技能、商家、商城、私聊、平台商品、需求信号等）**不用手动导 `migration_v2.sql`**：后端启动时的 `SchemaGuard` 会幂等执行 `db/ensure-v2.sql`，自动补表补列、写演示数据、回填本地商品图、补看板样本，日志会打印 `V2 表结构校验完成` 与 `V2.9.2 自检 | ...`。
> 演示账号由 `DataInitializer` 首次启动时用 BCrypt 创建：`admin`（超管）、`kbadmin`（知识库管理员）、`owner`（业主）、`merchant`（入驻商家），密码 `123456`；登录页点击标签会自动填充，蓝色商家按钮可一键进入商家端。

### 2.3 首次构建（**改过代码后也要重做**）

```bat
cd /d C:\Users\13649\WorkBuddy\2026-11-08-11-11-10\hr-rag\backend
mvn -DskipTests package

cd ..\frontend
npm install
```

> Windows 上 jar 会被运行中的后端锁住。**重新打包前先关掉后端控制台窗口**，否则报 `Unable to delete ...jar`。

---

## 3. 每次启动：方式 A · 一键（推荐）

**双击 `hr-rag\start.bat`**。脚本会依次：

1. 检查 `java` / `node` / `python`；探测 3306 端口，MySQL 没跑就打印启动指引（不强行改系统服务）；
2. 缺 jar 时自动 `mvn package`，缺 `node_modules` 时自动 `npm install`；
3. 逐个检查 6333 / 8080 / 5173，**已在监听的端口自动跳过**（不会重复起服务）；6333 会额外校验 `hr_rag_chunks` 集合是否存在，防止连到空库；
4. 新开 3 个控制台窗口跑 Qdrant Lite、后端（带 `local`、工作目录 `backend`）、前端；
5. 轮询 `/api/health`（最多约 60 秒），就绪后自动打开登录页。

看到 `=== Done ===` 即可。**停止**见第 5 节（最省事：双击 `stop.bat`）。

---

## 4. 每次启动：方式 B · 手动分步（便于排错）

开 **3 个独立的 CMD 窗口**，分别执行（不要关）：

**窗口 1 · 向量库**
```bat
cd /d C:\Users\13649\WorkBuddy\2026-11-08-11-11-10\hr-rag
python scripts\qdrant_lite.py 6333
```
看到 `listening on http://127.0.0.1:6333` 即成功。日志里的 `storage=...\backend\data\qdrant_lite.json` 是向量持久化文件。

**窗口 2 · 后端**
```bat
cd /d C:\Users\13649\WorkBuddy\2026-11-08-11-11-10\hr-rag\backend
java -jar target\hr-rag-backend.jar --spring.profiles.active=local --server.port=8080
```
看到 `Tomcat started on port 8080` 且无 `ERROR` 即成功（首次启动会自动补表，稍慢）。

**窗口 3 · 前端**
```bat
cd /d C:\Users\13649\WorkBuddy\2026-11-08-11-11-10\hr-rag\frontend
npm run dev
```
看到 `Local: http://localhost:5173/` 即成功。

> 想用生产构建：`npm run build` 生成 `frontend\dist\`，再用 Nginx 托管并反代 `/api`（参考 `deploy\nginx.conf`）。开发演示直接用 `npm run dev` 最省事。

---

## 5. 停止服务

**停止顺序**：前端 → 后端 → 向量库。后端停掉后才能重新打包 jar（否则文件被锁）。

### 方式 1 · 一键（推荐）

双击 **`stop.bat`**。它只结束「占用 5173 / 8080 / 6333 且进程名分别是 node / java / python」的进程；其他程序（例如 Docker 的端口转发）只提示、不杀。

先看会停什么、不实际执行：

```bat
stop.bat /dryrun
```

典型输出：

```text
=== HR-RAG stop ===
  [5173] node.exe PID 13680   --> Frontend-Vite
  [8080] java.exe PID 7508    --> Backend-SpringBoot
  [6333] python.exe PID 28400 --> Qdrant-Lite
MySQL80 service was NOT stopped (automatic service, keep it running).
```

### 方式 2 · 关窗口

直接关掉标题为 `HR-RAG qdrant-lite / backend / frontend` 的三个控制台窗口，或在窗口里按 `Ctrl+C`。这是最直观的方式，适合自己刚用 `start.bat` 启动的场景。

### 方式 3 · 手动按端口停

```bat
netstat -ano | findstr ":8080"
:: 取 LISTENING 那行最后一列的 PID
tasklist /FI "PID eq <pid>"
taskkill /PID <pid> /F
```

5173、6333 同理。**先确认进程名**再杀，避免误杀别的 Java / Node 程序。

### 关于 MySQL

`MySQL80` 是自动启动的 Windows 服务，**不用停**（停了下次启动项目还得手动开）。确实要停，用管理员 CMD：

```bat
net stop MySQL80
:: 下次启动：net start MySQL80
```

---

## 6. 启动后验收（按顺序点一遍）

```bat
curl http://127.0.0.1:8080/api/health
curl http://127.0.0.1:6333/collections
curl -s -o nul -w "%{http_code}" http://127.0.0.1:5173/
```

| # | 检查 | 预期 |
| --- | --- | --- |
| 1 | 浏览器打开登录页 | 出现 4 个演示账号标签 + 蓝色「入驻商家」按钮 |
| 2 | 点 `owner` 标签登录 | 进入业主端；问答页能提问并看到流式回答与溯源原文 |
| 3 | 进「装修好物」商城 | 平台商品 12 条、商家商品 6 件，**图片全部显示**（本地 SVG） |
| 4 | 用 `admin` 登录 → 系统组件状态 | `bge-m3` 1024 维、`bge-reranker-v2-m3` 已启用、Qdrant 可用 |
| 5 | 点蓝色「入驻商家」 | 直接进商家工作台 → 需求趋势看板 7 张图有数据、商品管理 6 件 |
| 6 | 业主端商品详情点「联系商家」 | 私聊可发消息；切换商家端「业主咨询」能收到 |

---

## 7. 常见故障速查

| 现象 | 原因 / 处理 |
| --- | --- |
| 页面 502、接口全挂 | 后台进程被回收了。**重新双击 `start.bat`**，脚本会跳过已占用的端口 |
| `Port 8080 was already in use` | `netstat -ano \| findstr ":8080"` 查 PID → `taskkill /PID <pid> /F`，再启动 |
| 打包报 jar 被占用 | 先关掉后端窗口（或按上条精确结束 java 进程），再 `mvn package` |
| 能登录但问答报错 / 溯源为空 / 模型降级 | 十有八九忘了 `--spring.profiles.active=local`，或工作目录不在 `backend`；也可能是 6333 的 Qdrant Lite 没起 |
| **6333 通但集合是空的**（`/collections` 返回 `[]`） | 本机 Docker Desktop 常会自启早期方案的 `qdrant` 容器并抢占 6333，里面是**空库**，Qdrant Lite 因此绑不上端口。执行 `docker stop qdrant`（可逆，不删数据）后重新运行 `start.bat`；要恢复旧容器用 `docker start qdrant`。脚本此时会打印 `[WARN] ... NO hr_rag_chunks collection` |
| `Access denied for user 'root'` | MySQL root 密码与配置不一致：设置环境变量 `MYSQL_PASSWORD` 覆盖，或改 `backend\application-local.yml`；**不要改源码里的默认值** |
| 导入 SQL 报中文乱码 / 1366 | 少了 `--default-character-set=utf8mb4` |
| 商品图片空白 | 现行版本已改用 `frontend\public\products\*.svg` 本地图，不依赖外网；若仍空白，`Ctrl+F5` 强刷并确认 Vite 在跑 |
| 看板图表空白 | `SchemaGuard` 启动时会补幂等演示样本；确认启动日志有 `V2.9.2 自检` 且后端是最新 jar |
| 前端能开但 `/api` 404 | Vite 代理目标 8080 没起来，先启动后端 |
| `stop.bat` 报 `nothing to stop` 但端口仍被占 | 占用者不是 node/java/python（例如 Docker 转发）。按端口手动查：`netstat -ano \| findstr ":端口"`，确认进程名后再决定是否 `taskkill`；Docker 场景用 `docker stop qdrant` |

**不要删的两个目录**：`backend\data\qdrant_lite.json`（向量点，删了要重建索引）、`backend\data\files\`（已上传的规范文档）。

---

## 8. 与旧文档的关系

- **`docs/13-第三方接手部署指南.md`：项目发给别人 / 换一台陌生电脑时先看这份**（含密钥模板、可选分支、打包脱敏建议）。本文档假设本机已配置好 `application-local.yml` 与历史数据。

- `docs/03-部署说明.md`：环境要求、接口验收、V2.x 各版本升级要点仍有参考价值；但其第 3 节 Docker Qdrant、第 4 节 Xinference 是 V2.2 之前的方案，**本机现行不用**。
- `README.md`：技术栈写的是初版 Qwen，当前实际为 DeepSeek `deepseek-chat` + 硅基流动 `BAAI/bge-m3` / `bge-reranker-v2-m3`。
- 版本演进与最新改动见 `docs/06-V2实施记录.md`（第 15 节为 V2.9.2）。

---

## 9. 最简清单（贴给同学 / 换台机器）

```
① 装 JDK17+ / Maven / Node18+ / Python3 / MySQL8（服务名 MySQL80，设自动启动）
② 空库导一次：mysql -uroot -p --default-character-set=utf8mb4 < sql\schema.sql / init_data.sql
③ 首次：cd backend && mvn -DskipTests package ；cd frontend && npm install
④ 以后每次：双击 hr-rag\start.bat
⑤ 浏览器 http://localhost:5173/#/login ，点演示账号标签即可
⑥ 停止：双击 hr-rag\stop.bat（MySQL 服务不用停）
```
