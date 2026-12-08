#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
V2 登录态链路冒烟测试（只依赖 Python 标准库）

用法：
    python scripts/smoke_v2.py             # 全部
    python scripts/smoke_v2.py favorites   # 收藏
    python scripts/smoke_v2.py hall        # 大厅
    python scripts/smoke_v2.py crawl       # 爬虫控制台（需先起 scripts/test_site.py 8099）

前置：后端已在 http://localhost:8080 运行，owner/123456、admin/123456、kbadmin/123456 可用。
"""
import json
import sys
import time
import urllib.error
import urllib.request

BASE = "http://localhost:8080/api"
PASS, FAIL, SKIP = [], [], []


def http(method, path, token=None, body=None, timeout=40):
    url = BASE + path
    data = None
    headers = {"Accept": "application/json"}
    if body is not None:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = "Bearer " + token
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8") or "{}")
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "ignore")
        try:
            return e.code, json.loads(raw or "{}")
        except json.JSONDecodeError:
            return e.code, {"raw": raw}


def ok(code, r):
    return code == 200 and isinstance(r, dict) and r.get("code") == 200


def check(name, cond, detail=""):
    if cond:
        PASS.append(name)
        print("  [PASS] %s" % name)
    else:
        FAIL.append(name)
        print("  [FAIL] %s  -> %s" % (name, json.dumps(detail, ensure_ascii=False)[:400]))


def skip(name, why):
    SKIP.append(name)
    print("  [SKIP] %s（%s）" % (name, why))


def login(username, password):
    code, r = http("POST", "/auth/login", body={"username": username, "password": password})
    if not ok(code, r):
        raise SystemExit("登录失败 %s: http=%s %s" % (username, code, r))
    return r["data"]["token"]


def all_messages(token):
    """拉全量会话消息，返回 [(sessionId, message), ...]"""
    out = []
    code, r = http("GET", "/chat/sessions", token)
    for s in (r.get("data") or []) if ok(code, r) else []:
        code2, r2 = http("GET", "/chat/sessions/%s/messages" % s["id"], token)
        if ok(code2, r2):
            for m in r2.get("data") or []:
                out.append((s["id"], m))
    return out


# --------------------------------------------------------------------------- #
def test_favorites(owner, other):
    print("\n== 收藏 ==")
    code, r = http("GET", "/favorites/folders", owner)
    check("收藏夹列表", ok(code, r), r)
    folders = r.get("data") or [] if ok(code, r) else []
    default = next((f for f in folders if f.get("isDefault") == 1), None)
    check("默认收藏夹自动创建", default is not None, folders)

    name = "冒烟夹%d" % int(time.time())
    code, r = http("POST", "/favorites/folders", owner, {"name": name})
    check("新建收藏夹", ok(code, r), r)
    folder_id = r.get("data") if ok(code, r) else None

    # 同名重复创建应被唯一键拦住
    code, r = http("POST", "/favorites/folders", owner, {"name": name})
    check("收藏夹重名被拒", not ok(code, r), r)

    msgs = all_messages(owner)
    target = next(((sid, m) for sid, m in msgs if m.get("role") == "assistant"), None)
    if not target:
        skip("收藏落库", "库里没有 assistant 消息")
        return
    sid, msg = target
    msg_id = msg["id"]
    print("  目标: session=%s message=%s" % (sid, msg_id))

    code, r = http("POST", "/favorites", owner,
                   {"targetType": "MESSAGE", "targetId": msg_id, "folderId": folder_id})
    check("新增收藏", ok(code, r), r)
    fav_id = r.get("data") if ok(code, r) else None

    code, r = http("GET", "/favorites/%s" % fav_id, owner)
    fav = r.get("data") or {}
    check("服务端回查生成快照", bool(fav.get("title")) and bool(fav.get("excerpt")),
          {"title": fav.get("title"), "len": len(fav.get("excerpt") or "")})
    check("保留回跳字段", fav.get("sessionId") == sid and fav.get("messageId") == msg_id,
          {"sessionId": fav.get("sessionId"), "messageId": fav.get("messageId")})
    check("归入指定收藏夹", fav.get("folderId") == folder_id, fav.get("folderId"))

    code, r = http("POST", "/favorites", owner, {"targetType": "MESSAGE", "targetId": msg_id})
    check("重复收藏幂等（不新增）", ok(code, r) and r.get("data") == fav_id, r)

    code, r = http("GET", "/favorites/status?targetType=MESSAGE&targetId=%s" % msg_id, owner)
    check("收藏状态=faved", ok(code, r) and (r.get("data") or {}).get("faved") is True, r)

    code, r = http("GET", "/favorites?current=1&size=10", owner)
    page = r.get("data") or {}
    check("收藏分页", ok(code, r) and page.get("total", 0) >= 1, page.get("total"))

    code, r = http("GET", "/favorites?current=1&size=10&folderId=-1", owner)
    check("未分类筛选（-1）", ok(code, r), r)

    code, r = http("PUT", "/favorites/%s" % fav_id, owner,
                   {"note": "冒烟备注", "tags": "防水,验收", "folderId": default["id"] if default else None})
    check("改备注/标签/移动分组", ok(code, r), r)
    code, r = http("GET", "/favorites/%s" % fav_id, owner)
    check("改动已生效", (r.get("data") or {}).get("note") == "冒烟备注"
          and (r.get("data") or {}).get("folderId") == (default["id"] if default else None), r.get("data"))

    code, r = http("GET", "/favorites/%s" % fav_id, other)
    check("数据隔离：他人读不到", not ok(code, r), {"http": code, "code": r.get("code")})
    code, r = http("DELETE", "/favorites/%s" % fav_id, other)
    check("数据隔离：他人删不掉", not ok(code, r), {"http": code, "code": r.get("code")})

    code, r = http("DELETE", "/favorites/target?targetType=MESSAGE&targetId=%s" % msg_id, owner)
    check("按目标取消收藏", ok(code, r), r)
    code, r = http("GET", "/favorites/status?targetType=MESSAGE&targetId=%s" % msg_id, owner)
    check("取消后 faved=false", ok(code, r) and (r.get("data") or {}).get("faved") is False, r)

    if folder_id:
        code, r = http("DELETE", "/favorites/folders/%s" % folder_id, owner)
        check("删除收藏夹", ok(code, r), r)


# --------------------------------------------------------------------------- #
def test_hall(owner, admin, other):
    print("\n== 大厅 ==")
    code, r = http("GET", "/hall?sort=new&current=1&size=5", owner)
    check("业主可读大厅列表", ok(code, r), r)
    code, r = http("GET", "/hall/hot-docs?limit=5", owner)
    check("规范热度榜", ok(code, r), r)

    msgs = all_messages(owner)
    with_src = next(((sid, m) for sid, m in msgs
                     if m.get("role") == "assistant" and (m.get("sources") or [])), None)
    without_src = next(((sid, m) for sid, m in msgs
                        if m.get("role") == "assistant" and not (m.get("sources") or [])), None)

    if without_src:
        code, r = http("POST", "/hall/publish", owner,
                       {"messageId": without_src[1]["id"], "anonymous": True})
        check("无引用回答被拒（防止放大幻觉）", not ok(code, r), r)

    post_id = None
    if with_src:
        code, r = http("POST", "/hall/publish", owner,
                       {"messageId": with_src[1]["id"], "anonymous": True, "category": "防水"})
        check("提交公开（带引用）", ok(code, r), r)
        post_id = r.get("data") if ok(code, r) else None
        code, r = http("GET", "/hall/my", owner)
        check("我的公开记录含待审", ok(code, r) and (r.get("data") or {}).get("total", 0) >= 1, r)
    else:
        skip("提交公开", "库里没有带 sources 的回答")

    code, r = http("GET", "/hall/admin/posts?current=1&size=20&status=PENDING", admin)
    check("后台待审列表", ok(code, r), r)
    pending = (r.get("data") or {}).get("records") or []
    if not post_id and pending:
        post_id = pending[0]["id"]
        print("  复用已有待审 id=%s" % post_id)

    code, r = http("GET", "/hall/admin/stats", admin)
    check("后台状态统计", ok(code, r) and isinstance(r.get("data"), dict), r)

    # 业主不能调后台接口
    code, r = http("GET", "/hall/admin/posts?current=1&size=5", owner)
    check("业主无后台权限", not ok(code, r), {"http": code, "code": r.get("code")})

    if not post_id:
        skip("审核→公开链路", "无待审数据")
        return

    code, r = http("POST", "/hall/admin/%s/review" % post_id, admin,
                   {"pass": True, "featured": True, "remark": "有引用依据，通过"})
    check("审核通过 + 设精选", ok(code, r), r)

    code, r = http("GET", "/hall/%s" % post_id, owner)
    detail = r.get("data") or {}
    check("公开后业主可见", ok(code, r) and detail.get("status") == "PUBLISHED", detail.get("status"))
    check("来源保存在详情里", bool(detail.get("sources")), len(detail.get("sources") or []))
    check("精选标记生效", detail.get("featured") is True, detail.get("featured"))
    base_like = detail.get("likeCount", 0)
    base_view = detail.get("viewCount", 0)

    code, r = http("GET", "/hall/%s" % post_id, other)
    check("他人浏览计数 +1", (r.get("data") or {}).get("viewCount") == base_view + 1,
          {"before": base_view, "after": (r.get("data") or {}).get("viewCount")})
    code, r = http("GET", "/hall/%s" % post_id, owner)
    check("作者本人浏览不计数", (r.get("data") or {}).get("viewCount") == base_view + 1,
          (r.get("data") or {}).get("viewCount"))

    code, r = http("POST", "/hall/%s/like" % post_id, owner)
    check("点赞", ok(code, r) and (r.get("data") or {}).get("liked") is True, r)
    code, r = http("POST", "/hall/%s/like" % post_id, owner)
    check("再点取消赞", ok(code, r) and (r.get("data") or {}).get("liked") is False, r)
    code, r = http("GET", "/hall/%s" % post_id, owner)
    check("点赞数回到原值", (r.get("data") or {}).get("likeCount") == base_like,
          {"before": base_like, "after": (r.get("data") or {}).get("likeCount")})

    code, r = http("POST", "/favorites", owner, {"targetType": "HALL", "targetId": post_id})
    check("收藏大厅问答", ok(code, r), r)
    fav_hall = r.get("data") if ok(code, r) else None

    code, r = http("POST", "/hall/%s/report" % post_id, owner, {"reason": "冒烟测试举报"})
    check("举报", ok(code, r), r)
    code, r = http("POST", "/hall/%s/report" % post_id, owner, {"reason": "重复举报"})
    check("重复举报被去重", (not ok(code, r)) and "已举报" in (r.get("message") or ""), r)
    code, r = http("GET", "/hall/admin/reports", admin)
    check("后台看到举报", ok(code, r) and len(r.get("data") or []) >= 1, r)

    code, r = http("POST", "/hall/admin/%s/status?status=HIDDEN" % post_id, admin)
    check("下架", ok(code, r), r)
    code, r = http("GET", "/hall/%s" % post_id, owner)
    check("下架后前台不可见", not ok(code, r) or (r.get("data") or {}).get("status") != "PUBLISHED",
          {"http": code, "status": (r.get("data") or {}).get("status")})
    code, r = http("POST", "/hall/%s/like" % post_id, owner)
    check("下架后不能点赞", not ok(code, r), r)

    if fav_hall:
        http("DELETE", "/favorites/%s" % fav_hall, owner)


# --------------------------------------------------------------------------- #
def test_crawl(admin):
    print("\n== 爬虫控制台 ==")
    code, r = http("GET", "/system/storage", admin)
    check("读存储根目录", ok(code, r), r)
    storage = r.get("data") or {}

    code, r = http("PUT", "/system/storage", admin, {"rootPath": "../etc"})
    check("拒绝相对路径作为根目录", not ok(code, r), r)
    code, r = http("PUT", "/system/storage", admin, {"rootPath": ""})
    check("拒绝空路径", not ok(code, r), r)

    # 之前被相对路径污染过的环境，这里顺带验证"恢复默认"并清干净
    if storage.get("source") == "后台配置":
        code, r = http("DELETE", "/system/storage", admin)
        check("恢复默认存储根目录", ok(code, r) and r.get("data") == storage.get("defaultRootPath"), r)
        root = storage.get("defaultRootPath")
    else:
        root = storage.get("rootPath")
    print("  存储根目录: %s" % root)

    task_name = "冒烟任务%d" % int(time.time())
    code, r = http("POST", "/crawler/tasks", admin,
                   {"taskName": task_name, "seedUrl": "http://127.0.0.1:8099/index.html",
                    "allowDomain": "127.0.0.1", "maxPages": 8, "rateLimitMs": 600,
                    "storageDir": "smoke/" + task_name})
    check("新建任务", ok(code, r), r)
    tid = r.get("data") if ok(code, r) else None
    if not tid:
        return
    print("  task id=%s, 存储根=%s" % (tid, root))

    code, r = http("PUT", "/crawler/tasks/%s/storage-dir" % tid, admin, {"storageDir": "../../escape"})
    check("拒绝任务子目录穿越", not ok(code, r), r)
    code, r = http("PUT", "/crawler/tasks/%s/storage-dir" % tid, admin, {"storageDir": "smoke/ok"})
    check("设置任务子目录", ok(code, r), r)

    code, r = http("POST", "/crawler/tasks/%s/start" % tid, admin)
    check("启动任务", ok(code, r), r)

    st = None
    for _ in range(45):
        time.sleep(2)
        _, rr = http("GET", "/crawler/tasks/%s" % tid, admin)
        st = (rr.get("data") or {}).get("status")
        if st in ("FINISHED", "FAILED", "STOPPED"):
            break
    check("任务跑完", st == "FINISHED", st)

    code, r = http("GET", "/crawler/tasks/%s/summary" % tid, admin)
    summary = r.get("data") or {}
    check("汇总有数据", ok(code, r) and summary.get("TOTAL", 0) > 0, summary)
    print("  汇总: %s" % json.dumps(summary, ensure_ascii=False))
    check("四类结果齐全",
          all(summary.get(k, 0) > 0 for k in ("SAVED", "TOO_SHORT", "HTTP_ERROR", "ROBOTS_DENY")),
          summary)
    check("汇总带存储目录", summary.get("taskStorageDir") == "smoke/ok", summary.get("taskStorageDir"))

    code, r = http("GET", "/crawler/tasks/%s/pages?current=1&size=50" % tid, admin)
    records = (r.get("data") or {}).get("records") or []
    check("逐页明细有记录", len(records) > 0, len(records))
    for p in records:
        print("    %-12s %-40s %s" % (p.get("result"), p.get("url"), p.get("reason") or ""))
    check("失败页都有人话原因",
          all(p.get("reason") for p in records if p.get("result") not in ("SAVED", "DUPLICATE")),
          [p.get("reason") for p in records if p.get("result") not in ("SAVED", "DUPLICATE")])
    saved = [p for p in records if p.get("result") == "SAVED"]
    check("SAVED 记录有落地文件与大小",
          bool(saved) and all(p.get("filePath") and (p.get("fileSize") or 0) > 0 for p in saved),
          saved[:1])
    if saved and root:
        import os
        rel = saved[0]["filePath"].replace("\\", "/")
        full = os.path.join(root, rel.replace("/", os.sep))
        check("落地文件真的存在且大小一致",
              os.path.exists(full) and os.path.getsize(full) == saved[0].get("fileSize"),
              {"path": full, "exists": os.path.exists(full),
               "size": os.path.getsize(full) if os.path.exists(full) else None,
               "record": saved[0].get("fileSize")})
        check("文件落在任务子目录内", rel.startswith("smoke/ok/"), rel)
    check("SAVED 记录有耗时", bool(saved) and all((p.get("durationMs") or 0) >= 0 for p in saved), saved[:1])
    check("明细含 HTTP 状态码", any(p.get("httpStatus") == 404 for p in records),
          [(p.get("url"), p.get("httpStatus")) for p in records])

    code, r = http("GET", "/crawler/tasks/%s/pages?current=1&size=50&result=TOO_SHORT" % tid, admin)
    filtered = (r.get("data") or {}).get("records") or []
    check("按结果筛选", ok(code, r) and all(x.get("result") == "TOO_SHORT" for x in filtered), len(filtered))

    code, r = http("GET", "/crawler/tasks/%s/pages?current=1&size=50&keyword=detail" % tid, admin)
    check("按关键字筛选 URL", ok(code, r), r)

    before = {(p.get("url"), p.get("result")) for p in records}
    code, r = http("POST", "/crawler/tasks/%s/resume" % tid, admin)
    check("断点续爬", ok(code, r), r)
    retry_n = r.get("data") if ok(code, r) else None
    print("  待重试页数: %s" % retry_n)

    st = None
    for _ in range(30):
        time.sleep(2)
        _, rr = http("GET", "/crawler/tasks/%s" % tid, admin)
        st = (rr.get("data") or {}).get("status")
        if st in ("FINISHED", "FAILED", "STOPPED"):
            break
    code, r = http("GET", "/crawler/tasks/%s/pages?current=1&size=100" % tid, admin)
    after = {(p.get("url"), p.get("result")) for p in (r.get("data") or {}).get("records") or []}
    check("续爬不重复落库（URL 唯一键）", after == before,
          {"新增": list(after - before), "丢失": list(before - after)})
    code, r = http("GET", "/crawler/tasks/%s/summary" % tid, admin)
    print("  续爬后汇总: %s" % json.dumps(r.get("data") or {}, ensure_ascii=False))

    code, r = http("DELETE", "/crawler/tasks/%s" % tid, admin)
    check("删除任务", ok(code, r), r)


def show_state(token):
    """打印知识库/检索现状，用于判断能否跑通"带引用的回答"。"""
    print("\n== 现状 ==")
    for path in ("/stats/overview", "/stats/health", "/stats/retrieval"):
        code, r = http("GET", path, token)
        print("  %-18s %s" % (path, json.dumps(r.get("data"), ensure_ascii=False)[:300]))
    msgs = all_messages(token)
    with_src = [m for _, m in msgs if m.get("role") == "assistant" and (m.get("sources") or [])]
    print("  会话消息 %d 条，其中带引用的回答 %d 条" % (len(msgs), len(with_src)))


# --------------------------------------------------------------------------- #
DEMO_DOC = """建筑防水工程技术规范（节选）

4.1 防水层构造
4.1.1 卫生间防水层应自地面延伸至墙面，淋浴区上翻高度不应小于1800mm，
其余墙面不应小于300mm，与浴缸、洗手盆接触部位应上翻至洁具边缘以上200mm。
4.1.2 地面防水层应坡向地漏，坡度宜为1%~1.5%，不得有积水倒坡部位。
4.1.3 管道穿过楼板处应预留孔洞并做密封处理，管根部位应设置附加层，
附加层沿管根上翻不小于200mm，平面宽度不小于200mm。

4.2 涂膜施工
4.2.1 涂膜防水施工宜分三遍进行，每遍涂刷方向应相互垂直，待上一遍涂膜表干后
方可进行下一遍施工。总厚度应符合设计要求，一般不小于1.5mm。
4.2.2 基层应坚实、平整、无空鼓、无起砂、无明水，阴阳角应做成圆弧形，
圆弧半径不小于20mm。基层含水率大于9%时不得施工。

4.3 闭水试验
4.3.1 防水层完工并验收合格后，应做24小时闭水试验。
4.3.2 蓄水深度不应小于20mm，蓄水高度以最高处不小于20mm为准。
4.3.3 闭水试验期间应到楼下对应部位检查，无渗漏、无湿渍为合格；
如有渗漏应查明原因并修补后重新试验。

4.4 饰面层与保护层
4.4.1 闭水试验合格后应及时施做保护层，防止后续工序破坏防水层。
4.4.2 铺贴饰面砖时不得在防水层上直接开孔打钉，需要固定时应采用专用胶粘剂。
"""


def upload_doc(token, filename, content, title, doc_no, category):
    """手工拼 multipart/form-data（标准库没有现成封装）"""
    boundary = "----smokeboundary%d" % int(time.time())
    parts = []
    for key, value in (("title", title), ("docNo", doc_no), ("category", category)):
        if value:
            parts.append(("--%s\r\nContent-Disposition: form-data; name=\"%s\"\r\n\r\n%s\r\n"
                          % (boundary, key, value)).encode("utf-8"))
    parts.append(("--%s\r\nContent-Disposition: form-data; name=\"file\"; filename=\"%s\"\r\n"
                  "Content-Type: text/plain; charset=utf-8\r\n\r\n" % (boundary, filename)).encode("utf-8"))
    parts.append(content.encode("utf-8"))
    parts.append(("\r\n--%s--\r\n" % boundary).encode("utf-8"))
    body = b"".join(parts)
    req = urllib.request.Request(BASE + "/documents/upload", data=body, method="POST",
                                 headers={"Content-Type": "multipart/form-data; boundary=" + boundary,
                                          "Authorization": "Bearer " + token,
                                          "Accept": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8") or "{}")
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read().decode("utf-8", "ignore") or "{}")


def seed(admin, owner):
    """灌一篇规范文档 → 审核 → 解析 → 向量化 → 提一个真实问题 → 看引用与埋点"""
    print("\n== 灌数据 / 真实问答链路 ==")
    code, r = http("GET", "/stats/health", admin)
    if ok(code, r) and (r.get("data") or {}).get("chunkTotal", 0) > 0:
        print("  知识库已有切片，跳过灌数据")
    else:
        code, r = upload_doc(admin, "建筑防水工程技术规范.txt", DEMO_DOC,
                             "建筑防水工程技术规范", "GB 50208-2011", "防水")
        check("上传文档（进入待审核）", ok(code, r), r)
        doc_id = r.get("data") if ok(code, r) else None
        if not doc_id:
            return
        code, r = http("GET", "/documents/%s" % doc_id, admin)
        check("上传后状态为待审核", (r.get("data") or {}).get("status") == "PENDING_REVIEW",
              (r.get("data") or {}).get("status"))

        code, r = http("POST", "/documents/%s/review" % doc_id, admin, {"pass": True, "remark": "格式规范，通过"})
        check("审核通过触发解析", ok(code, r), r)

        st = None
        for _ in range(30):
            time.sleep(1)
            _, rr = http("GET", "/documents/%s" % doc_id, admin)
            st = (rr.get("data") or {}).get("status")
            if st in ("PARSED", "FAILED", "INDEXED"):
                break
        check("解析出切片（PARSED）", st in ("PARSED", "INDEXED"), st)

        code, r = http("GET", "/documents/%s/chunks" % doc_id, admin)
        chunks = r.get("data") or []
        check("切片数量 > 0", len(chunks) > 0, len(chunks))
        if chunks:
            print("    首片: %s" % (chunks[0].get("content") or "")[:60].replace("\n", " "))

        code, r = http("POST", "/documents/%s/index" % doc_id, admin)
        print("    向量化: http=%s %s" % (code, json.dumps(r, ensure_ascii=False)[:160]))

    # 真实提问
    before_code, before = http("GET", "/stats/retrieval", admin)
    code, r = http("POST", "/chat/ask", owner,
                   {"question": "卫生间防水层从地面延伸至墙面的高度有什么要求？"}, timeout=120)
    check("提问成功", ok(code, r), r)
    ans = r.get("data") or {}
    check("回答非空", len(ans.get("answer") or "") > 20, ans.get("answer"))
    check("带引用来源", len(ans.get("sources") or []) > 0, len(ans.get("sources") or []))
    check("有追问建议", len(ans.get("suggestions") or []) > 0, ans.get("suggestions"))
    check("记录了耗时", (ans.get("latencyMs") or 0) > 0, ans.get("latencyMs"))
    print("    回答: %s" % (ans.get("answer") or "").replace("\n", " ")[:120])
    for s in (ans.get("sources") or [])[:3]:
        print("    引用[%s]: %s %s" % (s.get("rankNo"), s.get("docTitle"), s.get("docNo")))
    msg_id = ans.get("messageId")

    # 历史消息里也要带引用与建议（重新打开会话仍可回查）
    if ans.get("sessionId"):
        code, r = http("GET", "/chat/sessions/%s/messages" % ans["sessionId"], owner)
        msgs = r.get("data") or []
        last_asst = next((m for m in reversed(msgs) if m.get("role") == "assistant"), None) or {}
        check("历史消息保留引用", len(last_asst.get("sources") or []) > 0, len(last_asst.get("sources") or []))
        check("历史消息保留追问建议", len(last_asst.get("suggestions") or []) > 0, last_asst.get("suggestions"))

    # 问一个知识库里没有的问题 → 应走零命中兜底，不调模型
    code, r = http("POST", "/chat/ask", owner, {"question": "二手房交易契税怎么计算？"}, timeout=120)
    nohit = r.get("data") or {}
    check("零命中走兜底话术", ok(code, r) and "未检索到" in (nohit.get("answer") or ""), (nohit.get("answer") or "")[:60])
    check("零命中不带引用", not (nohit.get("sources") or []), len(nohit.get("sources") or []))

    code, r = http("GET", "/stats/retrieval", admin)
    data = r.get("data") or {}
    check("埋点：零命中被计数", data.get("noHitTotal", 0) >= 1, data)
    check("埋点：平均引用数 > 0", data.get("avgCitation", 0) > 0, data.get("avgCitation"))
    check("埋点：规范引用榜有数据", len(data.get("topDocs") or []) > 0, data.get("topDocs"))
    check("埋点：近期零命中问题可查", len(data.get("recentNoHit") or []) > 0, data.get("recentNoHit"))
    return msg_id


def demo(owner, admin):
    """留一条"已公开并精选"的大厅问答，方便登录后直接看到大厅不是空的。"""
    print("\n== 准备演示数据 ==")
    code, r = http("POST", "/chat/ask", owner,
                   {"question": "闭水试验要持续多长时间，蓄水深度是多少？"}, timeout=120)
    if not ok(code, r):
        print("  提问失败：%s" % r)
        return
    ans = r.get("data") or {}
    print("  回答: %s" % (ans.get("answer") or "").replace("\n", " ")[:100])

    code, r = http("POST", "/hall/publish", owner,
                   {"messageId": ans.get("messageId"), "anonymous": True, "category": "防水"})
    if not ok(code, r):
        print("  公开失败（可能无引用）：%s" % r)
        return
    post_id = r.get("data")
    code, r = http("POST", "/hall/admin/%s/review" % post_id, admin,
                   {"pass": True, "featured": True, "remark": "引用完整，设为精选"})
    print("  已公开精选: post_id=%s 审核=%s" % (post_id, "OK" if ok(code, r) else r))

    code, r = http("GET", "/hall?sort=hot&current=1&size=5", owner)
    posts = (r.get("data") or {}).get("records") or []
    print("  大厅当前 %d 条，首条: %s" % (len(posts), (posts[0].get("question") if posts else "-")))


def main():
    which = sys.argv[1] if len(sys.argv) > 1 else "all"
    print("登录…")
    owner = login("owner", "123456")
    admin = login("admin", "123456")
    other = login("kbadmin", "123456")
    print("  owner / admin / kbadmin 均登录成功")

    if which == "state":
        show_state(admin)
        return
    if which == "demo":
        demo(owner, admin)
        return
    if which in ("all", "hall"):
        seed(admin, owner)
        test_hall(owner, admin, other)
    if which in ("all", "favorites"):
        test_favorites(owner, other)
    if which in ("all", "crawl"):
        test_crawl(admin)

    print("\n===== 结果: %d 通过 / %d 失败 / %d 跳过 =====" % (len(PASS), len(FAIL), len(SKIP)))
    if FAIL:
        print("失败项: %s" % FAIL)
        sys.exit(1)


if __name__ == "__main__":
    main()
