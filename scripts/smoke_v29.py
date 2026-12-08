# -*- coding: utf-8 -*-
"""
V2.9 双区域商城 / 站内商品详情 / 业主-商家一对一私聊 全流程冒烟测试。

用法：
    python scripts/smoke_v29.py [--base http://127.0.0.1:8080/api]
                                [--owner owner] [--password 123456]

依赖：仅 Python 标准库；需要后端、MySQL、qdrant_lite 已启动，且已执行 V2.9 建表脚本。
统一口径：本系统业务错误是 HTTP 200 + R.code != 200，断言一律读响应体 code。
脚本可反复执行：每次用时间戳创建独立的商家与商品，收尾删除测试商品。
"""
import argparse
import json
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

BASE = "http://127.0.0.1:8080/api"
ROOT = Path(__file__).resolve().parent.parent
PASSED = []
FAILED = []

PLATFORM_HOSTS = {
    "淘宝": ("taobao.com",),
    "天猫": ("tmall.com",),
    "京东": ("jd.com", "3.cn"),
    "拼多多": ("yangkeduo.com", "pinduoduo.com"),
    "苏宁": ("suning.com",),
}


def check(cond, name, detail=""):
    if cond:
        PASSED.append(name)
        print(f"  [OK] {name}" + (f" | {detail}" if detail else ""))
    else:
        FAILED.append(name)
        print(f"  [FAIL] {name} | {detail}")


def call(method, path, data=None, token=None, timeout=90):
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
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        body = e.read()
        try:
            return e.code, json.loads(body.decode("utf-8"))
        except Exception:
            return e.code, {"message": body.decode("utf-8", "ignore")[:200]}
    except Exception as e:
        return -1, {"message": repr(e)}


def login(username, password):
    st, body = call("POST", "/auth/login", {"username": username, "password": password})
    return (body.get("data") or {}).get("token"), st, body


def biz(body):
    return (body or {}).get("code")


def ok(body):
    return biz(body) == 200


def denied(st, body):
    """业务失败：HTTP 403 或 HTTP200 + code=403"""
    return not ok(body) and (st == 403 or biz(body) in (401, 403, 400))


def summary():
    print(f"\n=== 结果：{len(PASSED)} 通过 / {len(FAILED)} 失败 ===")
    if FAILED:
        for name in FAILED:
            print("  - " + name)
    return 0 if not FAILED else 1


def main():
    global BASE
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default=BASE)
    ap.add_argument("--owner", default="owner")
    ap.add_argument("--password", default="123456")
    args = ap.parse_args()
    BASE = args.base.rstrip("/")
    stamp = str(int(time.time()))[-8:]
    print(f"=== V2.9 冒烟 @ {BASE} | stamp={stamp} ===\n")

    # ---------- 0. 服务与登录 ----------
    print("[0] 服务与登录")
    st, health = call("GET", "/health")
    check(st == 200 and ok(health), "健康检查可用", f"status={st} code={biz(health)}")
    owner_token, st, body = login(args.owner, args.password)
    admin_token, _, _ = login("admin", args.password)
    merchant_token, st, body = login("merchant", args.password)
    check(owner_token is not None, "业主账号登录成功")
    check(admin_token is not None, "管理员账号登录成功")
    check(merchant_token is not None, "merchant 演示账号登录成功", f"code={biz(body)}")
    if not all([owner_token, admin_token, merchant_token]):
        print("\n登录失败，后续无法继续。")
        return summary()

    st, body = call("GET", "/merchant/me", token=merchant_token)
    check(ok(body) and (body.get("data") or {}).get("id") == 1,
          "merchant 绑定「筑家建材示范店」且已入驻",
          f"name={(body.get('data') or {}).get('name')}")

    # ---------- 1. 登录页 merchant 演示账号（源码静态断言 + 角色隔离） ----------
    print("\n[1] 登录页 merchant 演示账号")
    login_src = (ROOT / "frontend/src/views/Login.vue").read_text(encoding="utf-8")
    for keyword, label in [
        ("MERCHANT_DEMO", "商家演示账号常量"),
        ("入驻商家", "明确标注角色"),
        ("点击进入商家端", "一键进入商家端入口"),
        ("quickMerchantLogin", "点击后直接登录的函数"),
        ("/merchant", "登录后跳转商家工作台"),
    ]:
        check(keyword in login_src, f"登录页包含：{label}")
    st, body = call("GET", "/mall/platform-products", token=merchant_token)
    check(denied(st, body), "商家账号不能进入业主端商城", f"status={st} code={biz(body)}")

    # ---------- 2. 平台商品区 ----------
    print("\n[2] 平台商品区（关键词搜索 / 平台过滤 / 外链直达）")
    st, body = call("GET", "/mall/platforms", token=owner_token)
    platforms = body.get("data") or []
    check(st == 200 and ok(body) and "淘宝" in platforms,
          "平台列表包含主流购物平台（淘宝）", f"platforms={platforms}")

    st, body = call("GET", "/mall/platform-products?keyword=" + urllib.parse.quote("防水"),
                    token=owner_token)
    rows = body.get("data") or []
    check(st == 200 and ok(body) and len(rows) >= 2,
          "按关键词「防水」搜到平台商品", f"count={len(rows)}")
    check(all(r.get("platform") and r.get("detailUrl") for r in rows),
          "每条平台商品都带来源平台与详情链接")
    link_ok = all(
        any(host in (r.get("detailUrl") or "") for host in PLATFORM_HOSTS.get(r.get("platform"), ()))
        for r in rows if r.get("source") == "CATALOG"
    )
    check(link_ok, "平台商品链接域名与来源平台一致（不会落到站内详情）")
    check(all(r.get("source") in ("CATALOG", "NETWORK") for r in rows),
          "平台卡片带数据来源标识")

    st, body = call("GET", "/mall/platform-products?platform=" + urllib.parse.quote("淘宝"),
                    token=owner_token)
    tb = body.get("data") or []
    check(ok(body) and len(tb) >= 3 and all(r.get("platform") == "淘宝" for r in tb),
          "按平台「淘宝」过滤生效", f"count={len(tb)}")

    st, body = call("GET", "/mall/platform-products?keyword=" + urllib.parse.quote("防水涂料") +
                    "&online=true", token=owner_token, timeout=90)
    check(st == 200 and ok(body) and isinstance(body.get("data"), list),
          "联网搜同款开关可用（外网不可达时静默降级）", f"count={len(body.get('data') or [])}")

    # ---------- 3. 商家商品区与站内商品详情终点 ----------
    print("\n[3] 入驻商家商品区与站内商品详情终点")
    st, body = call("GET", "/mall/merchants", token=owner_token)
    merchants = body.get("data") or []
    check(ok(body) and any(m.get("id") == 1 for m in merchants),
          "商家卡片列表包含已入驻商家", f"count={len(merchants)}")
    check(all("productCount" in m for m in merchants), "商家卡片带已录入商品数")

    st, body = call("GET", "/mall/merchant-products?page=1&size=12", token=owner_token)
    mpage = body.get("data") or {}
    mrows = mpage.get("records") or []
    check(ok(body) and len(mrows) > 0 and mpage.get("total", 0) > 0,
          "商家商品区返回商品（含审核 / 上架状态）", f"total={mpage.get('total')}")
    check(all(r.get("detailMode") in ("EXTERNAL", "INTERNAL") for r in mrows),
          "每条商家商品都带详情分流模式")

    st, body = call("GET", "/mall/merchant-products/1", token=owner_token)
    d1 = body.get("data") or {}
    check(ok(body) and all(k in d1 for k in
                           ("title", "priceMin", "priceMax", "description",
                            "category", "spec", "merchantName", "detailMode")),
          "站内详情终点返回名称/价格/基础信息/详细介绍",
          f"title={d1.get('title')} mode={d1.get('detailMode')}")
    detail_src = (ROOT / "frontend/src/views/ProductDetail.vue").read_text(encoding="utf-8")
    check("placeholderImage" in detail_src and "image-box" in detail_src,
          "详情终点始终展示图片区域（无主图时回退占位图）",
          f"imageUrl={d1.get('imageUrl')}")

    # ---------- 4. 商家新增 / 编辑 → 业主端同步 ----------
    print("\n[4] 商家端新增与编辑，业主端同步")
    title_a = f"V2.9 冒烟无链接商品 {stamp}"
    st, body = call("POST", "/merchant/products", {
        "title": title_a, "category": "涂料", "spec": "10kg/桶",
        "priceMin": 99, "priceMax": 199, "description": "冒烟测试用，未配置跳转 URL",
        "detailUrl": "", "imageUrl": "", "tags": [{"tagType": "SCENE", "tagValue": "防水"}]
    }, token=merchant_token)
    created = body.get("data") or {}
    pid = created.get("id")
    check(ok(body) and pid is not None, "商家新增商品成功", f"id={pid}")
    if not pid:
        return summary()

    st, body = call("GET", "/mall/merchant-products?keyword=" + urllib.parse.quote(title_a),
                    token=owner_token)
    synced = (body.get("data") or {}).get("records") or []
    check(ok(body) and any(r.get("id") == pid for r in synced),
          "新增后业主端商家商品区立即可见（同源）", f"matched={len(synced)}")
    check(any(r.get("id") == pid and r.get("detailMode") == "INTERNAL" for r in synced),
          "无 URL 商品在业主端标记为站内详情")

    st, body = call("GET", f"/mall/merchant-products/{pid}", token=owner_token)
    detail = body.get("data") or {}
    check(ok(body) and detail.get("detailMode") == "INTERNAL"
          and detail.get("title") == title_a
          and "冒烟测试用" in (detail.get("description") or ""),
          "站内详情终点承接无 URL 商品", f"mode={detail.get('detailMode')}")

    title_b = f"V2.9 冒烟淘宝同款 {stamp}"
    taobao_url = "https://s.taobao.com/search?q=fangshui"
    st, body = call("PUT", f"/merchant/products/{pid}", {
        "title": title_b, "category": "防水材料", "spec": "20kg/桶（已更新）",
        "priceMin": 168, "priceMax": 328, "description": "已更新详细介绍，并配置淘宝跳转 URL",
        "detailUrl": taobao_url, "imageUrl": "", "tags": [{"tagType": "SCENE", "tagValue": "防水"}]
    }, token=merchant_token)
    check(ok(body) and (body.get("data") or {}).get("title") == title_b,
          "商家可修改名称 / 介绍 / 基础信息 / 跳转 URL")

    st, body = call("GET", "/mall/merchant-products?keyword=" + urllib.parse.quote(title_b),
                    token=owner_token)
    synced2 = (body.get("data") or {}).get("records") or []
    hit = next((r for r in synced2 if r.get("id") == pid), {})
    check(hit.get("title") == title_b and hit.get("detailMode") == "EXTERNAL"
          and hit.get("detailUrl") == taobao_url and hit.get("spec") == "20kg/桶（已更新）",
          "业主端同步到最新名称 / 规格 / URL 且分流改为外跳", f"hit={bool(hit)}")

    st, body = call("GET", f"/mall/merchant-products/{pid}", token=owner_token)
    detail2 = body.get("data") or {}
    check(ok(body) and "已更新详细介绍" in (detail2.get("description") or "")
          and detail2.get("detailMode") == "EXTERNAL",
          "站内详情终点也同步展示最新介绍与跳转方式")

    # 两类商品不混淆：平台卡片必带 platform，商家卡片必带 detailMode，字段集互不串用
    check(all(r.get("platform") and not r.get("detailMode") for r in rows)
          and all(r.get("detailMode") and not r.get("platform") for r in mrows),
          "两类商品卡片字段集互不串用（platform vs detailMode）")

    # ---------- 5. 一对一私聊 ----------
    print("\n[5] 业主与商家一对一私聊（会话 / 收发 / 隔离）")
    st, body = call("POST", "/dm/conversations", {
        "merchantId": 1, "productId": pid,
        "content": f"您好，想咨询「{title_b}」的库存。"
    }, token=owner_token)
    conv = body.get("data") or {}
    cid = conv.get("id")
    check(ok(body) and cid is not None and conv.get("selfRole") == "OWNER",
          "业主从商品发起会话成功", f"id={cid} peer={conv.get('peerName')}")

    st, body = call("GET", "/dm/conversations", token=merchant_token)
    m_convs = body.get("data") or []
    check(ok(body) and any(c.get("id") == cid for c in m_convs),
          "商家端会话列表可见该会话", f"count={len(m_convs)}")
    check(all(c.get("selfRole") == "MERCHANT" for c in m_convs),
          "商家端所有会话标记为 MERCHANT 身份")

    st, body = call("GET", f"/dm/conversations/{cid}/messages", token=owner_token)
    owner_msgs = body.get("data") or []
    check(ok(body) and any("库存" in (m.get("content") or "") for m in owner_msgs),
          "业主能看到发起时携带的首条咨询消息", f"count={len(owner_msgs)}")

    merchant_text = f"商家回复 {stamp}：有现货，规格 20kg/桶。"
    st, body = call("POST", f"/dm/conversations/{cid}/messages",
                    {"content": merchant_text}, token=merchant_token)
    check(ok(body) and (body.get("data") or {}).get("mine") is True,
          "商家发送消息成功")
    st, body = call("GET", f"/dm/conversations/{cid}/messages", token=owner_token)
    check(ok(body) and any(m.get("content") == merchant_text and m.get("mine") is False
                           for m in (body.get("data") or [])),
          "业主端收到商家回复（mine 按身份正确计算）")

    owner_text = f"业主追问 {stamp}：可以提供检测报告吗？"
    st, body = call("POST", f"/dm/conversations/{cid}/messages",
                    {"content": owner_text}, token=owner_token)
    check(ok(body), "业主发送消息成功")
    st, body = call("GET", f"/dm/conversations/{cid}/messages", token=merchant_token)
    check(ok(body) and any(m.get("content") == owner_text and m.get("mine") is False
                           for m in (body.get("data") or [])),
          "商家端收到业主追问（双向收发一致）")

    st, body = call("GET", "/dm/conversations", token=owner_token)
    owner_conv = next((c for c in (body.get("data") or []) if c.get("id") == cid), {})
    check(owner_conv.get("unread") == 0, "读取消息后业主未读清零", f"unread={owner_conv.get('unread')}")

    # ---------- 6. 第二个商家：跨商家 / 跨身份隔离 ----------
    print("\n[6] 跨商家与跨身份隔离")
    credit_b = "SMOKE" + stamp + "B"
    st, body = call("POST", "/merchant/apply", {
        "name": "V2.9 冒烟第二商家" + stamp, "creditCode": credit_b, "category": "卫浴",
        "contactName": "测试联系人", "contactPhone": "138" + stamp,
        "contactEmail": "smoke29-" + stamp + "@example.com",
        "intro": "用于验证商家数据隔离", "qualificationUrl": None
    })
    mid_b = (body.get("data") or {}).get("id")
    user_b, pass_b = "smoke29_m" + stamp, "Smoke29@" + stamp
    st, body = call("POST", f"/admin/merchants/{mid_b}/audit", {
        "pass": True, "reason": "", "createAccount": True,
        "username": user_b, "password": pass_b
    }, token=admin_token)
    check(ok(body) and (body.get("data") or {}).get("status") == "APPROVED",
          "创建第二个已入驻商家用于隔离验证")
    token_b, st, body = login(user_b, pass_b)
    check(token_b is not None, "第二个商家账号可登录")
    if not token_b:
        return summary()

    st, body = call("POST", "/dm/conversations", {
        "merchantId": mid_b, "productId": None, "content": "咨询第二商家商品"
    }, token=owner_token)
    cid_b = (body.get("data") or {}).get("id")
    check(cid_b is not None and cid_b != cid, "业主与第二商家建立独立会话", f"id={cid_b}")

    st, body = call("GET", f"/dm/conversations/{cid_b}/messages", token=merchant_token)
    check(denied(st, body), "商家 A 不能读取商家 B 的会话", f"status={st} code={biz(body)}")
    st, body = call("POST", f"/dm/conversations/{cid_b}/messages",
                    {"content": "越权测试"}, token=merchant_token)
    check(denied(st, body), "商家 A 不能往商家 B 的会话发消息", f"status={st} code={biz(body)}")
    st, body = call("GET", f"/dm/conversations/{cid}/messages", token=token_b)
    check(denied(st, body), "商家 B 不能读取商家 A 的会话", f"status={st} code={biz(body)}")
    st, body = call("PUT", f"/merchant/products/{pid}", {
        "title": "越权修改", "category": "涂料", "detailUrl": "", "tags": []
    }, token=token_b)
    check(denied(st, body), "商家 B 不能修改商家 A 的商品", f"status={st} code={biz(body)}")

    st, body = call("GET", "/dm/conversations", token=token_b)
    b_convs = body.get("data") or []
    check(ok(body) and all(c.get("merchantId") == mid_b for c in b_convs),
          "商家 B 的会话列表只含自己店铺的会话", f"count={len(b_convs)}")

    st, body = call("POST", "/dm/conversations", {"merchantId": 1, "content": "商家不能发起"},
                    token=merchant_token)
    check(denied(st, body), "商家账号不能发起业主会话", f"status={st} code={biz(body)}")

    # ---------- 7. 前端路由与统一分流（源码静态断言） ----------
    print("\n[7] 前端入口与跳转分流（源码静态断言）")
    router_src = (ROOT / "frontend/src/router/index.js").read_text(encoding="utf-8")
    for keyword, label in [
        ("/mall/product/:id", "站内商品详情终点路由"),
        ("/messages", "业主私信路由"),
        ("MerchantMessages.vue", "商家私信路由"),
    ]:
        check(keyword in router_src, f"路由包含：{label}")
    util_src = (ROOT / "frontend/src/utils/product.js").read_text(encoding="utf-8")
    check("isPlatformProduct" in util_src and "openProduct" in util_src,
          "存在统一的两类商品跳转分流工具")
    mall_src = (ROOT / "frontend/src/views/Mall.vue").read_text(encoding="utf-8")
    check("平台商品区" in mall_src and "入驻商家商品区" in mall_src
          and "mallPlatformProducts" in mall_src and "mallMerchantProducts" in mall_src,
          "商城拆分为两个独立区域且各用各的数据接口")
    check("contactMerchant" in mall_src and "openProduct" in util_src,
          "商品 / 商家卡片提供发起会话与详情入口")
    prod_src = (ROOT / "frontend/src/components/ProductCards.vue").read_text(encoding="utf-8")
    check("openProduct" in prod_src and "联系商家" in prod_src,
          "问答商品卡片也走同一详情终点且可联系商家")

    # ---------- 8. 清理 ----------
    print("\n[8] 清理测试商品")
    st, body = call("DELETE", f"/merchant/products/{pid}", token=merchant_token)
    check(ok(body), "测试商品已删除", f"code={biz(body)}")
    st, body = call("GET", f"/mall/merchant-products/{pid}", token=owner_token)
    check(not ok(body), "删除后站内详情终点不再返回该商品", f"code={biz(body)}")

    return summary()


if __name__ == "__main__":
    sys.exit(main())
