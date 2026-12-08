# -*- coding: utf-8 -*-
"""
V2.7 内置技能 / 多轮上下文 / 结构化报告导出 全流程冒烟测试。

用法：
    python scripts/smoke_v27.py [--base http://127.0.0.1:8080/api]
                                [--owner owner] [--owner-pass 123456]
                                [--admin admin] [--admin-pass 123456]

依赖：仅 Python 标准库；需要后端已启动、知识库已入库、生成模型可用。
脚本可反复执行：临时账号与临时报告会自动清理，业主账号保留一份演示报告。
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


def check(cond, name, detail=""):
    if cond:
        PASSED.append(name)
        print(f"  [OK] {name}" + (f" | {detail}" if detail else ""))
    else:
        FAILED.append(name)
        print(f"  [FAIL] {name} | {detail}")


def call(method, path, data=None, token=None, timeout=200, raw=False):
    req = urllib.request.Request(
        BASE + path,
        method=method,
        data=(json.dumps(data, ensure_ascii=False).encode("utf-8") if data is not None else None),
        headers={
            "Content-Type": "application/json;charset=UTF-8",
            **({"Authorization": "Bearer " + token} if token else {}),
        },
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
    return ((body.get("data") or {}).get("token"), st, body)


def biz(body):
    """本系统统一用 HTTP 200 + R.code 表达业务错误（见 GlobalExceptionHandler）"""
    return (body or {}).get("code")


def brief(events):
    """SSE 事件摘要：把成百上千个 delta 折叠成计数，保持验收输出可读"""
    counts = {}
    for e in events:
        counts[e] = counts.get(e, 0) + 1
    return ", ".join(f"{k}×{v}" if v > 1 else k for k, v in counts.items())


def sse_ask(payload, token, timeout=200):
    """读取 SSE 流，返回 (events, done_data)"""
    req = urllib.request.Request(
        BASE + "/chat/ask/stream",
        method="POST",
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
                data_lines.append(line[5:].lstrip(" "))
    return events, done


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="http://127.0.0.1:8080/api")
    ap.add_argument("--owner", default="owner")
    ap.add_argument("--owner-pass", default="123456")
    ap.add_argument("--admin", default="admin")
    ap.add_argument("--admin-pass", default="123456")
    args = ap.parse_args()
    global BASE
    BASE = args.base.rstrip("/")

    print("=" * 74)
    print("V2.7 冒烟：内置技能 / 结构化报告 / 多轮上下文 / 导出 / 权限隔离")
    print("=" * 74)

    # ---------- 1. 匿名与登录 ----------
    print("\n[1] 认证与权限边界")
    st, _ = call("GET", "/skills")
    check(st == 401, "未登录访问技能目录返回 401", f"status={st}")
    owner_token, st, _ = login(args.owner, args.owner_pass)
    check(bool(owner_token), "业主账号登录成功", f"status={st}")
    if not owner_token:
        print("业主登录失败，后续用例无法执行")
        sys.exit(1)
    admin_token, st, _ = login(args.admin, args.admin_pass)
    check(bool(admin_token), "超管账号登录成功", f"status={st}")

    # ---------- 2. 技能目录与意图识别 ----------
    print("\n[2] 技能目录与意图自动判断")
    st, body = call("GET", "/skills", token=owner_token)
    skills = body.get("data") or []
    check(st == 200 and len(skills) >= 6, "技能目录 ≥6 个", f"count={len(skills)}")
    check(all(s.get("params") for s in skills), "每个技能都带参数定义（前端可动态渲染表单）")
    codes = {s["code"] for s in skills}
    check({"BUDGET_PLAN", "STYLE_PLAN", "MATERIAL_GUIDE", "CONSTRUCTION_PLAN",
           "ACCEPTANCE_CHECK", "AFTERSALE_GUARD"} <= codes, "六类家装场景技能齐备")

    for question, expect in [
        ("89平三室 20万预算怎么分配", "BUDGET_PLAN"),
        ("卫生间防水验收看什么", "ACCEPTANCE_CHECK"),
        ("墙面开裂渗水谁负责", "AFTERSALE_GUARD"),
    ]:
        st, body = call("GET", "/skills/detect?question=" + urllib.parse.quote(question), token=owner_token)
        d = body.get("data")
        check(d is not None and d.get("code") == expect,
              f"意图识别「{question[:12]}」→ {expect}",
              f"实际={None if not d else d.get('code')}")
    st, body = call("GET", "/skills/detect?question=" + urllib.parse.quote("今天天气怎么样"), token=owner_token)
    check(body.get("data") is None, "无关问题不返回技能（不打扰用户）")

    # ---------- 3. 缺参追问 → 续跑 ----------
    print("\n[3] 多轮式参数补齐（C-02）")
    st, body = call("POST", "/skills/run",
                    {"skillCode": "ACCEPTANCE_CHECK", "question": "竣工验收自查", "params": {}},
                    token=owner_token)
    pending = body.get("data") or {}
    check(pending.get("status") == "NEED_PARAMS", "缺参时返回 NEED_PARAMS 而非空报告",
          f"status={pending.get('status')}")
    check(bool(pending.get("questions")) and bool(pending.get("runId")),
          "返回逐项追问与 runId", f"questions={len(pending.get('questions') or [])}")
    check(pending.get("report") is None, "缺参不落空报告")
    run_id = pending.get("runId")

    st, body = call("POST", "/skills/run",
                    {"skillCode": "ACCEPTANCE_CHECK", "runId": run_id,
                     "params": {"scope": "卫生间", "stage": "竣工交付"},
                     "question": "卫生间防水验收看什么"},
                    token=owner_token)
    done = body.get("data") or {}
    check(done.get("status") == "DONE" and done.get("runId") == run_id,
          "补参续跑复用同一条记录并生成报告", f"status={done.get('status')} runId={done.get('runId')}")
    report = done.get("report") or {}
    secs = report.get("sections") or []
    check(len(secs) >= 3, "报告含 ≥3 个结构化分节", f"sections={len(secs)} types={[s.get('type') for s in secs]}")
    srcs = report.get("sources") or []
    check(len(srcs) >= 1 and all(isinstance(s.get("score"), (int, float)) for s in srcs),
          "溯源带具体相关度数值（不出现『相关度 -』）",
          f"count={len(srcs)} scores={[s.get('score') for s in srcs[:3]]}")
    check(all(s.get("rankNo") for s in srcs), "溯源序号与引用锚点一一对应")
    check(bool(report.get("disclaimers")), "报告带免责声明",
          f"count={len(report.get('disclaimers') or [])}")
    check(all((s.get("citeIds") or []) == [] or
              all(1 <= n <= len(srcs) for n in s.get("citeIds")) for s in secs),
          "引用编号均在溯源范围内（无越界幻觉）")

    # ---------- 4. 导出（快照，不重调模型） ----------
    print("\n[4] 结构化报告导出（C-03）")
    st, md, headers = call("GET", f"/skills/runs/{run_id}/export?format=md", token=owner_token, raw=True)
    md_text = md.decode("utf-8")
    check(st == 200 and "attachment" in (headers.get("Content-Disposition") or ""),
          "Markdown 导出为文件下载（带 Content-Disposition）")
    check(report.get("title", "") in md_text and "## 免责声明" in md_text,
          "Markdown 内容含标题、分节与免责声明")
    st, html, _ = call("GET", f"/skills/runs/{run_id}/export?format=html", token=owner_token, raw=True)
    html_text = html.decode("utf-8")
    check("<!DOCTYPE html>" in html_text and "@media print" in html_text,
          "HTML 导出可浏览器打印为 PDF")
    check("相关度" in html_text, "HTML 报告含相关度数值")
    st, md2, _ = call("GET", f"/skills/runs/{run_id}/export?format=md", token=owner_token, raw=True)
    check(md == md2, "重复导出内容完全一致（读快照，不重新生成）")
    st, body = call("GET", f"/skills/runs/99999999/export?format=md", token=owner_token)
    check(biz(body) == 404, "导出不存在的报告返回业务码 404", f"status={st} code={biz(body)}")

    # ---------- 5. 历史回看与越权 ----------
    print("\n[5] 报告快照回看与数据隔离")
    st, body = call("GET", "/skills/runs", token=owner_token)
    runs = body.get("data") or []
    check(any(r.get("id") == run_id for r in runs), "「我的报告」列表含本次报告",
          f"total={len(runs)}")
    st, body = call("GET", f"/skills/runs/{run_id}", token=owner_token)
    detail = body.get("data") or {}
    check(detail.get("status") == "DONE" and (detail.get("report") or {}).get("title") == report.get("title"),
          "详情回看与生成时快照一致")

    suffix = str(int(time.time()))[-6:]
    temp_user = f"v27_smoke_{suffix}"
    temp_email = f"v27.smoke.{suffix}@example.com"
    st, body = call("POST", "/users",
                    {"username": temp_user, "password": "Test@123456", "realName": "冒烟临时户主",
                     "phone": f"137{suffix:0>8}"[-11:], "email": temp_email,
                     "roleCode": "OWNER", "remark": "smoke_v27"},
                    token=admin_token)
    temp_id = (body.get("data") or {}).get("id") if isinstance(body.get("data"), dict) else body.get("data")
    other_token, st, _ = login(temp_user, "Test@123456")
    if other_token:
        st, body = call("GET", f"/skills/runs/{run_id}", token=other_token)
        check(biz(body) == 403, "其他业主查看他人报告返回业务码 403", f"status={st} code={biz(body)}")
        st2, body2 = call("DELETE", f"/skills/runs/{run_id}", token=other_token)
        check(biz(body2) == 403, "其他业主删除他人报告返回业务码 403", f"status={st2} code={biz(body2)}")
        st3, body3 = call("GET", "/skills/runs", token=other_token)
        check(not (body3.get("data") or []), "其他业主看不到他人报告列表")
        # 越权删除后原报告仍然可读，验证确实没有被删掉
        st4, body4 = call("GET", f"/skills/runs/{run_id}", token=owner_token)
        check(st4 == 200 and (body4.get("data") or {}).get("status") == "DONE",
              "越权删除未影响原报告", f"status={st4}")
    else:
        check(False, "临时户主账号创建/登录", f"status={st}")

    # ---------- 6. 多轮上下文与问答回归 ----------
    print("\n[6] 多轮上下文（C-01）与问答链路回归")
    # 选真实能命中知识库的验收类问题：预算类问法会被防幻觉闸门正确拒答，
    # 拒答时按设计不推 delta、也不给技能卡片，不能拿来验证技能链路。
    q1 = "卫生间防水验收看什么？"
    events, done_view = sse_ask({"sessionId": None, "question": q1,
                                 "mode": "standard", "useHouse": False}, owner_token)
    check("sources" in events and "done" in events,
          "SSE 事件序列含 sources/done", f"events={brief(events)}")
    check(done_view is not None and isinstance(done_view.get("sessionId"), int),
          "SSE done 返回会话 ID")
    cached1 = (done_view or {}).get("cached")
    check("delta" in events or cached1 is True,
          "SSE 首轮：未命中缓存推 delta，命中缓存则一次性给全文",
          f"cached={cached1} events={brief(events)}")
    card = (done_view or {}).get("skillCard") or (done_view or {}).get("skillcard")
    check(card is not None and card.get("code") in codes,
          "回答自动识别内置技能并给出卡片", f"card={None if not card else card.get('code')}")
    check("skill" in events, "SSE 推送 skill 事件", f"events={brief(events)}")

    sid = (done_view or {}).get("sessionId")
    # 第二轮走 SSE 并带历史：必然绕开语义缓存，可同时验证指代消解与 delta 打字机
    events2, done2 = sse_ask({"sessionId": sid, "question": "那蓄水试验要做多久？",
                              "mode": "standard", "useHouse": False}, owner_token)
    a2 = done2 or {}
    check("sources" in events2 and "done" in events2 and bool(a2.get("answer")),
          "同会话第二轮问答成功（SSE）", f"events={brief(events2)}")
    check("delta" in events2, "带上下文的第二轮逐段推流 delta", f"events={brief(events2)}")
    check(a2.get("cached") is False, "带多轮上下文时不命中语义缓存（防串味）",
          f"cached={a2.get('cached')}")
    check(len(a2.get("sources") or []) > 0, "第二轮仍有国标溯源",
          f"sources={len(a2.get('sources') or [])}")

    st, body = call("GET", f"/chat/sessions/{sid}/messages", token=owner_token)
    msgs = body.get("data") or []
    check(len(msgs) >= 4, "会话历史完整落库（两轮问答共 4 条消息）", f"count={len(msgs)}")

    # ---------- 7. 既有功能不受影响 ----------
    print("\n[7] 既有能力回归（不调模型）")
    for path, label in [("/house", "我的房屋"), ("/favorites/folders", "我的收藏"),
                        ("/hall/hot-docs?limit=3", "问答大厅"), ("/chat/sessions", "会话列表"),
                        ("/health", "健康检查")]:
        st, body = call("GET", path, token=owner_token)
        check(st == 200, f"{label}接口可用", f"status={st}")
    st, body = call("GET", "/changelog", token=owner_token)
    check(biz(body) == 403, "业主访问系统迭代日志被权限隔离", f"status={st} code={biz(body)}")
    st, body = call("GET", "/changelog", token=admin_token)
    check(st == 200 and biz(body) == 200, "超管可读取系统迭代日志", f"status={st} code={biz(body)}")

    # ---------- 清理 ----------
    print("\n[8] 清理临时数据")
    if other_token:
        # 临时账号无权删除他人报告，用超管账号清理由它产生的数据（本用例未生成报告）
        pass
    if temp_id and admin_token:
        st, _ = call("DELETE", f"/users/{temp_id}", token=admin_token)
        check(st == 200, "临时户主账号已清理", f"status={st}")

    print("\n" + "=" * 74)
    print(f"结果：{len(PASSED)} 项通过 / {len(FAILED)} 项失败")
    if FAILED:
        print("失败项：" + "; ".join(FAILED))
    print(f"演示报告保留：runId={run_id}（业主账号「{args.owner}」的技能广场中可回看）")
    print("=" * 74)
    sys.exit(1 if FAILED else 0)


if __name__ == "__main__":
    main()
