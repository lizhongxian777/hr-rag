# -*- coding: utf-8 -*-
"""
V2.8 商家 / 商城子系统 全流程冒烟测试。

用法：
    python scripts/smoke_v28.py [--base http://127.0.0.1:8080/api]
                                [--owner owner] [--owner-pass 123456]
                                [--admin admin] [--admin-pass 123456]
                                [--with-llm]

依赖：仅 Python 标准库；需要后端、MySQL、qdrant_lite 已启动。
脚本可反复执行：每次用时间戳生成全新的入驻主体与商家账号，不污染既有数据。
统一口径：本系统业务错误是 HTTP 200 + R.code != 200，断言一律读响应体 code。
"""
import argparse
import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = "http://127.0.0.1:8080/api"
PASSED = []
FAILED = []
WITH_LLM = False


def check(cond, name, detail=""):
    if cond:
        PASSED.append(name)
        print(f"  [OK] {name}" + (f" | {detail}" if detail else ""))
    else:
        FAILED.append(name)
        print(f"  [FAIL] {name} | {detail}")


def call(method, path, data=None, token=None, timeout=200, raw=False):
    # 中文筛选值（卫生间 / ≤5万）必须百分号编码，否则 http.client 会按 latin-1 直接抛错
    url = BASE + urllib.parse.quote(path, safe="/?&=%:,")
    req = urllib.request.Request(
        url,
        method=method,
        data=(json.dumps(data, ensure_ascii=False).encode("utf-8") if data is not None else None),
        headers={"Content-Type": "application/json;charset=UTF-8",
                 **({"Authorization": "Bearer " + token} if token else {})},
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            payload = resp.read()
            if raw:
                return resp.status, payload, dict(resp.headers)
            return resp.status, json.loads(payload.decode("utf-8"))
    except urllib.error.HTTPError as e:
        body = e.read()
        try:
            return e.code, json.loads(body.decode("utf-8"))
        except Exception:
            return e.code, {"message": body.decode("utf-8", "ignore")[:200]}
    except Exception as e:
        return -1, {"message": str(e)}


def login(username, password):
    st, body = call("POST", "/auth/login", {"username": username, "password": password})
    return (body.get("data") or {}).get("token"), st, body


def biz(body):
    """业务错误码：HTTP 200 时读 R.code；HTTP 非 200 时直接返回状态码"""
    return (body or {}).get("code")


def ok(body):
    return biz(body) == 200


def brief(events):
    counts = {}
    for e in events:
        counts[e] = counts.get(e, 0) + 1
    return ", ".join(f"{k}×{v}" if v > 1 else k for k, v in counts.items())


def sse_ask(payload, token, timeout=240):
    """读取 SSE 流，返回 (事件名列表, done 视图)"""
    req = urllib.request.Request(
        BASE + "/chat/ask/stream", method="POST",
        data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
        headers={"Content-Type": "application/json;charset=UTF-8",
                 "Authorization": "Bearer " + token},
    )
    events, done = [], None
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        event, data_lines = "message", []
        for raw_line in resp:
            line = raw_line.decode("utf-8", errors="ignore").rstrip("\r\n")
            if line == "":
                if event != "message":
                    text = "\n".join(data_lines)
                    events.append(event)
                    if event == "done":
                        done = json.loads(text)
                event, data_lines = "message", []
                if done is not None:
                    break
                continue
            if line.startswith("event:"):
                event = line[6:].strip()
            elif line.startswith("data:"):
                data_lines.append(line[5:].strip())
    return events, done


def main():
    global BASE, WITH_LLM
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default=BASE)
    ap.add_argument("--owner", default="owner")
    ap.add_argument("--owner-pass", default="123456")
    ap.add_argument("--admin", default="admin")
    ap.add_argument("--admin-pass", default="123456")
    ap.add_argument("--with-llm", action="store_true", help="真实调用大模型做一次 AI 趋势解读")
    args = ap.parse_args()
    BASE = args.base.rstrip("/")
    WITH_LLM = args.with_llm
    stamp = str(int(time.time()))[-8:]
    print(f"=== V2.8 冒烟 @ {BASE} | stamp={stamp} ===\n")

    # ---------- 0. 服务与登录 ----------
    print("[0] 服务与基础登录")
    st, health = call("GET", "/health")
    check(st == 200, "健康检查可用", f"status={st}")
    owner_token, st, body = login(args.owner, args.owner_pass)
    check(owner_token is not None, "业主账号登录成功", f"code={biz(body)}")
    admin_token, st, body = login(args.admin, args.admin_pass)
    check(admin_token is not None, "管理员账号登录成功", f"code={biz(body)}")
    if not owner_token or not admin_token:
        print("\n登录失败，后续无法继续。")
        return summary()

    # ---------- 1. 匿名入驻 + 防刷 ----------
    print("\n[1] 商家入驻申请与防刷")
    credit = "SMOKE" + stamp + "X"
    phone = "139" + stamp
    apply_req = {
        "name": "冒烟测试建材商行" + stamp, "creditCode": credit, "category": "防水材料",
        "contactName": "测试联系人", "contactPhone": phone,
        "contactEmail": "smoke-" + stamp + "@example.com", "intro": "V2.8 冒烟自动创建的测试商家",
        "qualificationUrl": None,
    }
    st, body = call("POST", "/merchant/apply", apply_req)
    check(st == 200 and ok(body) and (body.get("data") or {}).get("status") == "PENDING",
          "匿名提交入驻申请成功（默认 PENDING）", f"code={biz(body)} data={body.get('data')}")
    mid = (body.get("data") or {}).get("id")
    st, body = call("POST", "/merchant/apply", apply_req)
    check(not ok(body), "同一企业重复提交被拒绝", f"code={biz(body)} msg={body.get('message')}")
    st, body = call("POST", "/merchant/apply", {**apply_req, "creditCode": None})
    check(not ok(body), "同一手机号 10 分钟内重复提交被拒绝", f"code={biz(body)} msg={body.get('message')}")
    st, body = call("POST", "/merchant/apply", {"name": "", "contactName": "", "contactPhone": ""})
    check(not ok(body) or st == 400, "空字段入驻申请被校验拦截", f"status={st} code={biz(body)}")

    # ---------- 2. 管理端审核状态机 ----------
    print("\n[2] 管理端入驻审核状态机")
    st, body = call("GET", "/admin/merchants?status=PENDING", token=admin_token)
    pending = body.get("data") or []
    check(st == 200 and ok(body) and any(m.get("id") == mid for m in pending),
          "待审核列表包含新申请", f"count={len(pending)}")
    st, body = call("POST", f"/admin/merchants/{mid}/audit", {"pass": False, "reason": ""}, token=admin_token)
    check(not ok(body), "驳回未填原因被拒绝", f"code={biz(body)} msg={body.get('message')}")
    st, body = call("POST", f"/admin/merchants/{mid}/audit",
                    {"pass": False, "reason": "资质附件不清晰，请补充"}, token=admin_token)
    check(ok(body) and body["data"].get("status") == "REJECTED",
          "驳回后状态为 REJECTED 且带原因", f"status={(body.get('data') or {}).get('status')}")
    merchant_user = "smoke_m" + stamp
    merchant_pass = "Smoke@" + stamp
    st, body = call("POST", f"/admin/merchants/{mid}/audit",
                    {"pass": True, "reason": "", "createAccount": True,
                     "username": merchant_user, "password": merchant_pass}, token=admin_token)
    check(ok(body) and body["data"].get("status") == "APPROVED"
          and isinstance(body["data"].get("boundUserId"), int),
          "审核通过并创建绑定商家主体的 MERCHANT 账号",
          f"boundUserId={(body.get('data') or {}).get('boundUserId')}")
    st, body = call("GET", f"/admin/merchants/{mid}/logs", token=admin_token)
    actions = [x.get("action") for x in (body.get("data") or [])]
    check(ok(body) and "APPLY" in actions and "REJECT" in actions
          and "APPROVE" in actions and "CREATE_ACCOUNT" in actions,
          "审核留痕完整（APPLY/REJECT/APPROVE/CREATE_ACCOUNT）", f"actions={actions}")
    st, body = call("GET", "/admin/merchants", token=owner_token)
    check(not ok(body) or biz(body) == 403, "业主访问管理端入驻列表被拒绝", f"code={biz(body)}")

    # ---------- 3. 角色权限隔离 ----------
    print("\n[3] 商家账号与权限隔离")
    m_token, st, body = login(merchant_user, merchant_pass)
    check(m_token is not None, "新建商家账号可登录", f"code={biz(body)}")
    if not m_token:
        return summary()
    st, body = call("GET", "/merchant/me", token=m_token)
    check(ok(body) and body["data"].get("status") == "APPROVED" and body["data"].get("id") == mid,
          "商家只能看到自己的主体信息", f"id={(body.get('data') or {}).get('id')}")
    st, body = call("GET", "/merchant/me", token=owner_token)
    check(not ok(body), "业主访问商家资料接口被拒绝（未绑定商家）", f"code={biz(body)} msg={body.get('message')}")
    st, body = call("GET", "/chat/sessions", token=m_token)
    check(not ok(body), "商家账号不能访问业主端问答（无 chat:use）", f"code={biz(body)}")
    st, body = call("GET", "/mall/products", token=m_token)
    check(not ok(body), "商家账号不能访问业主端商城", f"code={biz(body)}")
    st, body = call("GET", "/admin/merchants", token=m_token)
    check(not ok(body), "商家账号不能访问管理端审核接口", f"code={biz(body)}")
    st, body = call("GET", "/merchant/products")
    check(not ok(body) or st in (401, 403), "未登录访问商家接口被拒绝", f"status={st} code={biz(body)}")

    # ---------- 4. 商品管理与审核 ----------
    print("\n[4] 商品管理、合规词与审核状态机")
    bad = {"title": "符合国标的防水涂料", "category": "涂料", "priceMin": 100,
           "priceMax": 200, "description": "国标认证产品", "tags": []}
    st, body = call("POST", "/merchant/products", bad, token=m_token)
    check(not ok(body), "商品文案蹭「符合国标」被合规拦截", f"code={biz(body)} msg={body.get('message')}")
    st, body = call("POST", "/merchant/products",
                    {"title": "价格倒挂测试", "priceMin": 900, "priceMax": 100}, token=m_token)
    check(not ok(body), "价格区间倒挂被校验拦截", f"code={biz(body)}")
    product_req = {
        "title": "冒烟测试卫生间防水涂料 " + stamp, "category": "涂料", "spec": "20kg/桶",
        "priceMin": 268, "priceMax": 398, "detailUrl": "https://example.com/smoke/" + stamp,
        "imageUrl": None, "description": "卫生间与厨房地面防水施工用，参数以检测报告为准",
        "tags": [{"tagType": "SCENE", "tagValue": "卫生间"},
                 {"tagType": "SCENE", "tagValue": "防水"},
                 {"tagType": "MATERIAL", "tagValue": "涂料"},
                 {"tagType": "BUDGET", "tagValue": "≤5万"},
                 {"tagType": "LAYOUT", "tagValue": "小户型"},
                 {"tagType": "STYLE", "tagValue": "通用"}],
    }
    st, body = call("POST", "/merchant/products", product_req, token=m_token)
    pid = (body.get("data") or {}).get("id")
    check(ok(body) and pid is not None and body["data"].get("auditStatus") == "DRAFT",
          "新增商品落库为草稿", f"id={pid} status={(body.get('data') or {}).get('auditStatus')}")
    check(len((body.get("data") or {}).get("tags") or []) == 6, "五维场景标签完整回写",
          f"tags={len((body.get('data') or {}).get('tags') or [])}")
    st, body = call("POST", f"/merchant/products/{pid}/sale?onSale=true", token=m_token)
    check(not ok(body), "未审核商品不能上架", f"code={biz(body)}")
    st, body = call("POST", f"/merchant/products/{pid}/submit", token=m_token)
    check(ok(body) and body["data"].get("auditStatus") == "PENDING",
          "提交审核后状态为 PENDING", f"status={(body.get('data') or {}).get('auditStatus')}")
    st, body = call("PUT", f"/merchant/products/{pid}", product_req, token=m_token)
    check(not ok(body), "审核中的商品不允许修改", f"code={biz(body)}")
    st, body = call("GET", "/admin/products?auditStatus=PENDING", token=admin_token)
    check(ok(body) and any(p.get("id") == pid for p in (body.get("data") or [])),
          "管理端待审核列表包含该商品", f"count={len(body.get('data') or [])}")
    st, body = call("POST", f"/admin/products/{pid}/audit", {"pass": True, "reason": ""}, token=admin_token)
    check(ok(body) and body["data"].get("auditStatus") == "APPROVED",
          "管理端审核通过商品", f"status={(body.get('data') or {}).get('auditStatus')}")
    st, body = call("POST", f"/merchant/products/{pid}/sale?onSale=true", token=m_token)
    check(ok(body) and body["data"].get("saleStatus") == "ON_SALE",
          "商家上架已审核商品", f"sale={(body.get('data') or {}).get('saleStatus')}")
    st, body = call("PUT", f"/merchant/products/{pid}", product_req, token=m_token)
    check(ok(body) and body["data"].get("auditStatus") == "DRAFT",
          "改动已通过商品自动退回草稿并下架（防偷换文案）",
          f"status={(body.get('data') or {}).get('auditStatus')}")
    # 重新走一遍审核 + 上架，保证后续商城 / 问答能命中
    call("POST", f"/merchant/products/{pid}/submit", token=m_token)
    call("POST", f"/admin/products/{pid}/audit", {"pass": True, "reason": ""}, token=admin_token)
    call("POST", f"/merchant/products/{pid}/sale?onSale=true", token=m_token)

    # ---------- 5. 业主商城 ----------
    print("\n[5] 独立商城与五维筛选")
    st, body = call("GET", "/mall/filters", token=owner_token)
    f = body.get("data") or {}
    check(ok(body) and all(k in f for k in ("scenes", "categories", "budgets", "layouts", "styles")),
          "五维筛选枚举完整", f"scenes={len(f.get('scenes') or [])} categories={len(f.get('categories') or [])}")
    check("卫生间" in (f.get("scenes") or []) and "≤5万" in (f.get("budgets") or []),
          "筛选值来自真实已上架商品标签", f"scenes={(f.get('scenes') or [])[:5]}")
    st, body = call("GET", "/mall/products?page=1&size=12", token=owner_token)
    page = body.get("data") or {}
    records = page.get("records") or []
    check(ok(body) and len(records) > 0 and page.get("total", 0) >= len(records),
          "商城分页返回已上架商品", f"total={page.get('total')} records={len(records)}")
    check(all(isinstance(r.get("matchScore"), (int, float)) for r in records),
          "每条商品都有具体数值的匹配度（不是 -）",
          f"scores={[r.get('matchScore') for r in records[:4]]}")
    st, body = call("GET", "/mall/products?scene=卫生间&budget=≤5万&layout=小户型",
                    token=owner_token)
    hit = (body.get("data") or {}).get("records") or []
    check(ok(body) and any(r.get("id") == pid for r in hit),
          "场景 + 预算 + 户型组合筛选命中新商品", f"count={len(hit)}")
    st, body = call("GET", "/mall/products?keyword=" + stamp, token=owner_token)
    check(ok(body) and any(r.get("id") == pid for r in ((body.get("data") or {}).get("records") or [])),
          "关键词搜索命中新商品")
    st, body = call("GET", "/mall/products?scene=不存在的场景XYZ", token=owner_token)
    check(ok(body) and not ((body.get("data") or {}).get("records") or []),
          "无命中筛选返回空列表而不是全量商品")

    # ---------- 6. 问答下方商品卡片 ----------
    print("\n[6] 国标溯源回答下方商品卡片与防幻觉边界")
    st, body = call("POST", "/chat/ask",
                    {"sessionId": None, "question": "卫生间防水验收要看哪些内容？",
                     "mode": "standard", "useHouse": False}, token=owner_token)
    a = body.get("data") or {}
    products = a.get("products") or []
    check(st == 200 and ok(body), "国标溯源问答成功", f"noHit={a.get('noHit')} sources={len(a.get('sources') or [])}")
    if not a.get("noHit"):
        check(len(products) > 0, "有依据时按场景挂出商品卡片", f"count={len(products)}")
        check(all(isinstance(p.get("matchScore"), (int, float)) and p.get("matchScore") > 0 for p in products),
              "商品卡片匹配度为具体正数", f"scores={[p.get('matchScore') for p in products[:4]]}")
        check(all(p.get("reason") for p in products), "每条卡片都有可读命中原因",
              f"reason={(products[0].get('reason') if products else '')[:40]}")
        check(len(products) <= 6, "商品卡片最多 6 条", f"count={len(products)}")
    else:
        check(True, "有依据时按场景挂出商品卡片（本次拒答，跳过）", "noHit=true")
    st, body = call("POST", "/chat/ask",
                    {"sessionId": None, "question": "墙面开裂渗水谁负责？保修期怎么算？",
                     "mode": "standard", "useHouse": False}, token=owner_token)
    a2 = body.get("data") or {}
    check(not (a2.get("products") or []), "售后 / 维权类问题不推商品（避免投诉现场导购）",
          f"count={len(a2.get('products') or [])}")
    st, body = call("POST", "/chat/ask",
                    {"sessionId": None, "question": "量子纠缠如何影响瓷砖铺贴？",
                     "mode": "standard", "useHouse": False}, token=owner_token)
    a3 = body.get("data") or {}
    check(a3.get("noHit") is True and not (a3.get("products") or []),
          "防幻觉闸门拒答时不挂商品", f"noHit={a3.get('noHit')} products={len(a3.get('products') or [])}")
    # 用「同会话第二轮」做 SSE：带历史必然跳过语义缓存，才会出现 delta 打字机。
    # 若直接重复上面的问题，会命中语义缓存只推 sources/done，这不是缺陷（见测试方案第 12 节）。
    st, body = call("POST", "/chat/sessions", {"title": "V2.8 SSE 多轮验证"}, token=owner_token)
    sse_sid = body.get("data")
    call("POST", "/chat/ask",
         {"sessionId": sse_sid, "question": "卫生间防水验收看什么？",
          "mode": "standard", "useHouse": False}, token=owner_token)
    events, done = sse_ask({"sessionId": sse_sid, "question": "那蓄水试验要做多久？",
                            "mode": "standard", "useHouse": False}, owner_token)
    check("sources" in events and "delta" in events and "done" in events,
          "SSE 事件序列 sources/delta/done 完整（多轮绕过缓存）", f"events={brief(events)}")
    check("products" in events or bool((done or {}).get("products")),
          "SSE 推送 products 事件或 done 携带商品卡片", f"events={brief(events)}")

    # ---------- 7. 点击埋点 ----------
    print("\n[7] 商品点击埋点与脱敏需求信号")
    st, body = call("POST", "/mall/click",
                    {"productId": pid, "source": "CHAT", "scene": "卫生间", "position": 1},
                    token=owner_token)
    check(ok(body), "CHAT 来源点击埋点成功", f"code={biz(body)}")
    st, body = call("POST", "/mall/click",
                    {"productId": pid, "source": "MALL", "scene": "卫生间", "position": 2},
                    token=owner_token)
    check(ok(body), "MALL 来源点击埋点成功", f"code={biz(body)}")
    st, body = call("POST", "/mall/click", {"productId": 99999999}, token=owner_token)
    check(not ok(body), "不存在商品点击返回业务错误", f"code={biz(body)}")

    # ---------- 8. 商家看板与 AI 解读 ----------
    print("\n[8] 脱敏需求看板与 AI 趋势解读")
    if WITH_LLM:
        # 小样本保护要求 ≥5 条脱敏提问；用真实国标溯源问答补足样本，不直接改库
        for i in range(8):
            st, probe = call("GET", "/merchant/dashboard?days=7", token=m_token)
            if (probe.get("data") or {}).get("sampleSize", 0) >= 5:
                break
            call("POST", "/chat/ask",
                 {"sessionId": None, "question": f"卫生间防水施工第 {i + 1} 个验收要点是什么？",
                  "mode": "standard", "useHouse": False}, token=owner_token)
    st, body = call("GET", "/merchant/dashboard?days=7", token=m_token)
    board = body.get("data") or {}
    check(ok(body) and all(k in board for k in
                           ("days", "sampleSize", "enough", "topQuestions", "topScenes",
                            "topCategories", "topBudgets", "topLayouts", "productClicks", "trend", "notice")),
          "看板 11 个字段完整", f"days={board.get('days')} sample={board.get('sampleSize')} enough={board.get('enough')}")
    check(board.get("sampleSize", -1) >= 3, "业主提问已写入脱敏需求信号",
          f"sampleSize={board.get('sampleSize')}")
    check(any("卫生间" in str(x.get("label")) or "防水" in str(x.get("label"))
              for x in (board.get("topScenes") or [])) or board.get("sampleSize", 0) == 0,
          "热门场景聚合含本轮提问场景", f"topScenes={(board.get('topScenes') or [])[:4]}")
    st, body = call("GET", "/merchant/dashboard?days=30", token=m_token)
    check(ok(body) and (body.get("data") or {}).get("days") == 30, "30 日窗口切换生效")
    st, body = call("GET", "/merchant/dashboard?days=7", token=owner_token)
    check(not ok(body), "业主不能查看商家看板", f"code={biz(body)}")
    if board.get("enough") and WITH_LLM:
        st, body = call("POST", "/merchant/insight",
                        {"question": "最近业主最关心哪些装修场景？我该主推什么品类？", "days": 7},
                        token=m_token, timeout=200)
        ins = body.get("data") or {}
        check(ok(body) and bool(ins.get("answer")) and "非市场调研结论" in ins.get("answer", ""),
              "AI 趋势解读生成并保留免责声明",
              f"model={ins.get('model')} latency={ins.get('latencyMs')}ms len={len(ins.get('answer') or '')}")
        st, body = call("GET", "/merchant/insights", token=m_token)
        check(ok(body) and len(body.get("data") or []) > 0, "AI 解读历史可回看",
              f"count={len(body.get('data') or [])}")
    elif board.get("enough"):
        check(True, "样本充足但未加 --with-llm，跳过 AI 解读（可加参数复测）", "skipped")
    else:
        st, body = call("POST", "/merchant/insight", {"question": "趋势如何？", "days": 7}, token=m_token)
        check(not ok(body), "样本不足时拒绝生成趋势结论（不编造）",
              f"sample={board.get('sampleSize')} code={biz(body)}")

    # ---------- 9. 越权与停用 ----------
    print("\n[9] 商家数据隔离、停用与恢复")
    st, body = call("GET", "/merchant/products", token=m_token)
    mine = body.get("data") or []
    check(ok(body) and all(p.get("merchantId") == mid for p in mine),
          "商家商品列表只含本商家数据", f"count={len(mine)}")
    st, body = call("DELETE", "/merchant/products/1", token=m_token)
    check(not ok(body), "商家不能删除演示商家的商品（越权被拦）", f"code={biz(body)} msg={body.get('message')}")
    st, body = call("POST", f"/admin/merchants/{mid}/toggle",
                    {"enabled": False, "reason": "冒烟测试停用"}, token=admin_token)
    check(ok(body) and body["data"].get("status") == "DISABLED", "管理端停用商家",
          f"status={(body.get('data') or {}).get('status')}")
    st, body = call("GET", "/mall/products?keyword=" + stamp, token=owner_token)
    check(ok(body) and not ((body.get("data") or {}).get("records") or []),
          "停用商家后其商品自动下架、商城不再展示")
    _, st, body2 = login(merchant_user, merchant_pass)
    check(not ok(body2) or st != 200, "停用后商家账号被禁用", f"status={st} code={biz(body2)}")
    st, body = call("POST", f"/admin/merchants/{mid}/toggle", {"enabled": True}, token=admin_token)
    check(ok(body) and body["data"].get("status") == "APPROVED", "恢复商家",
          f"status={(body.get('data') or {}).get('status')}")
    m_token2, st, body = login(merchant_user, merchant_pass)
    check(m_token2 is not None, "恢复后商家账号可重新登录", f"code={biz(body)}")

    # ---------- 10. 既有能力回归 ----------
    print("\n[10] 既有接口回归")
    for path, label in [("/skills", "技能广场目录"), ("/skills/runs", "我的报告"),
                        ("/house", "我的房屋"), ("/favorites/folders", "我的收藏"),
                        ("/hall/hot-docs?limit=3", "问答大厅"), ("/chat/sessions", "会话列表")]:
        st, body = call("GET", path, token=owner_token)
        check(ok(body) or st == 200, f"{label}接口可用", f"status={st} code={biz(body)}")
    st, body = call("GET", "/changelog", token=admin_token)
    check(ok(body), "管理员可查看系统迭代日志", f"count={len(body.get('data') or [])}")
    st, body = call("POST", "/chat/ask",
                    {"sessionId": None, "question": "室内防水工程有哪些国家标准要求？",
                     "mode": "standard", "useHouse": False}, token=owner_token)
    check(st == 200 and ok(body), "标准国标溯源问答回归正常",
          f"sources={len((body.get('data') or {}).get('sources') or [])}")

    # ---------- 11. 清理测试商品 ----------
    print("\n[11] 清理")
    st, body = call("DELETE", f"/merchant/products/{pid}", token=(m_token2 or m_token))
    check(ok(body), "测试商品可删除", f"code={biz(body)}")
    print(f"\n测试商家主体 id={mid}，商家账号 {merchant_user} / {merchant_pass}（保留用于演示）")
    return summary()


def summary():
    total = len(PASSED) + len(FAILED)
    print("\n" + "=" * 60)
    print(f"结果：{len(PASSED)}/{total} 通过")
    if FAILED:
        print("失败项：")
        for f in FAILED:
            print("  - " + f)
    print("=" * 60)
    return 0 if not FAILED else 1


if __name__ == "__main__":
    sys.exit(main())
