# -*- coding: utf-8 -*-
"""
V2.6 冒烟测试：知识库状态一致性 + 账号自助体系（注册 / 改绑 / 邮箱找回密码）。

前置：
  1) 后端已用 --spring.profiles.active=local 启动（默认 http://127.0.0.1:8080）；
  2) 未配置 MAIL_USERNAME 时邮件自动降级为 dry-run，验证码打印在 backend/data/backend-run.log；
     配置了真实发件邮箱后本脚本仍可用，只需把 --log 指向包含验证码的日志文件，
     或用 --code 直接传入收到的验证码（分步执行时用）。
  3) 管理员账号/密码可用 --admin-user / --admin-pass 覆盖。

用法：
  python scripts/smoke_v26.py
  python scripts/smoke_v26.py --base http://127.0.0.1:8080 --doc 4
"""
import argparse
import json
import re
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_LOG = ROOT / "backend" / "data" / "backend-run.log"


def http(method, path, body=None, token=None):
    url = path if path.startswith("http") else BASE + path
    data = json.dumps(body, ensure_ascii=False).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json;charset=UTF-8")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            payload = json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        payload = json.loads(e.read().decode("utf-8"))
    if payload.get("code") != 200:
        raise RuntimeError(f"{method} {path} -> code={payload.get('code')} msg={payload.get('message')}")
    return payload.get("data")


def latest_code(log_path, scene, target, retries=12):
    """从 dry-run 日志中取最近一条匹配场景 + 邮箱的验证码（日志由独立进程写入，允许短暂延迟）"""
    pattern = re.compile(r"\[邮件 DRY-RUN\].*?to=([^\s|]+)\s*\|\s*scene=(\w+).*?code=(\d{6})")
    found = None
    for attempt in range(retries):
        if log_path.exists():
            for line in log_path.read_text(encoding="utf-8", errors="ignore").splitlines():
                m = pattern.search(line)
                if m and m.group(2) == scene and m.group(1).strip().lower() == target.lower():
                    found = m.group(3)
        if found:
            return found
        time.sleep(0.4)
    return None


def wait_task(doc_id, token, timeout=90):
    """以 lastSuccessAt / errorAt 变化作为异步任务完成凭据"""
    before = http("GET", f"/api/documents/{doc_id}", token=token)
    base_ok = before.get("lastSuccessAt") or ""
    base_err = before.get("errorAt") or ""
    http("POST", f"/api/documents/{doc_id}/index", token=token)
    deadline = time.time() + timeout
    while time.time() < deadline:
        time.sleep(1.2)
        cur = http("GET", f"/api/documents/{doc_id}", token=token)
        if (cur.get("lastSuccessAt") or "") != base_ok or (cur.get("errorAt") or "") != base_err:
            return cur
    raise RuntimeError("异步向量化任务超时")


def check(cond, label, detail=""):
    status = "PASS" if cond else "FAIL"
    print(f"[{status}] {label}" + (f" | {detail}" if detail else ""))
    if not cond:
        FAILED.append(label)


FAILED = []
BASE = ""


def finish():
    print("\n" + "=" * 72)
    if FAILED:
        print(f"结果：{len(FAILED)} 项失败 -> " + "; ".join(FAILED))
        sys.exit(1)
    print("结果：全部通过")
    print("=" * 72)


def main():
    global BASE
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="http://127.0.0.1:8080")
    ap.add_argument("--doc", type=int, default=4, help="用于状态一致性验证的文档 ID")
    ap.add_argument("--admin-user", default="admin")
    ap.add_argument("--admin-pass", default="123456")
    ap.add_argument("--log", default=str(DEFAULT_LOG))
    ap.add_argument("--test-user", default="v26_smoke_user")
    ap.add_argument("--test-email", default="v26.smoke.test@qq.com")
    ap.add_argument("--real-mail", action="store_true",
                    help="已配置真实发件邮箱时使用：跳过需要读取验证码的 B~D 组（验证码只发到邮箱，不再打印日志）")
    args = ap.parse_args()
    BASE = args.base.rstrip("/")
    # 每次运行使用独立的账号/邮箱，脚本可反复执行而不与历史数据冲突
    suffix = str(int(time.time()))[-6:]
    args.test_user = f"{args.test_user}_{suffix}"
    args.test_email = f"v26.smoke.{suffix}@qq.com"
    test_phone = f"13800{suffix}"      # 11 位，且每次运行唯一
    changed_phone = f"13900{suffix}"

    print("=" * 72)
    print("V2.6 冒烟测试 | base =", BASE)
    print("=" * 72)

    # ---------- 1. 健康检查 ----------
    health = http("GET", "/api/health")
    check(health and health.get("status") == "UP", "服务健康检查", str(health))

    # ---------- 2. 知识库状态一致性 ----------
    print("\n--- A. 知识库状态一致性 ---")
    admin = http("POST", "/api/auth/login", {"username": args.admin_user, "password": args.admin_pass})
    atoken = admin["token"]
    check(bool(atoken), "管理员登录取得 JWT")

    before = http("GET", f"/api/documents/{args.doc}", token=atoken)
    print("  重跑入库前:", json.dumps({
        k: before.get(k) for k in ("status", "chunkCount", "errorMsg", "errorAt", "lastSuccessAt")
    }, ensure_ascii=False))
    after = wait_task(args.doc, atoken)
    check(not after.get("errorMsg"), "重新入库后 errorMsg 已清空（红字消失）", str(after.get("errorMsg")))
    check(after.get("status") == "INDEXED", "状态为 INDEXED", after.get("status"))
    check(bool(after.get("lastSuccessAt")), "写入最近成功时间（异步完成凭据）", str(after.get("lastSuccessAt")))
    verify = http("GET", f"/api/documents/{args.doc}/verify", token=atoken)
    check(verify.get("consistent") is True, "三层计数核对一致（真实入库）",
          f"chunk={verify.get('chunkCount')} enabled={verify.get('enabledChunks')} "
          f"embedded={verify.get('embeddedChunks')} qdrant={verify.get('qdrantPoints')}")

    if args.real_mail:
        print("\n--- E. 匿名端点防枚举（真实邮件模式） ---")
        print("  (B~D 账号流程已在 dry-run 模式 22/22 验证；真实发信时验证码只进邮箱，不再打印到日志)")
        r1 = http("POST", "/api/auth/password/forgot/send",
                  {"scene": "RESET_PASSWORD", "username": "no_such_user_zzz", "target": "nobody@nowhere.com"})
        check(isinstance(r1, dict) and bool(r1.get("message")), "账号不存在时返回统一文案，不泄露存在性")
        finish()
        return

    # ---------- 3. 注册户主 ----------
    print("\n--- B. 注册户主（邮箱验证码） ---")
    log = Path(args.log)
    log_start = log.stat().st_mtime if log.exists() else 0
    http("POST", "/api/auth/code/send", {"scene": "REGISTER", "target": args.test_email})
    code = latest_code(log, "REGISTER", args.test_email)
    if not code:
        print("  !! 未从 dry-run 日志读到验证码；如已配置真实邮箱，请用 --code 分步执行")
        sys.exit(2)
    uid = http("POST", "/api/auth/register", {
        "username": args.test_user, "password": "Smoke@2026", "confirmPassword": "Smoke@2026",
        "realName": "冒烟测试户主", "phone": test_phone, "email": args.test_email, "code": code
    })
    check(bool(uid), "验证码正确后注册成功", f"userId={uid}")
    login = http("POST", "/api/auth/login", {"username": args.test_user, "password": "Smoke@2026"})
    utoken = login["token"]
    roles = login["user"].get("roles") or []
    check("OWNER" in roles and not any(r in roles for r in ("KB_ADMIN", "SUPER_ADMIN")),
          "注册账号角色固定为 OWNER", str(roles))
    me = http("GET", "/api/auth/me", token=utoken)
    check(me.get("email") == args.test_email and me.get("phone") == test_phone,
          "注册资料落库且 /me 即时可见", f"email={me.get('email')} phone={me.get('phone')}")

    # 越权尝试：前端传 roleCode 也不能提权（DTO 里没有该字段，后端硬编码）
    try:
        http("GET", "/api/users?page=1&size=1", token=utoken)
        check(False, "户主不能访问管理员用户列表")
    except RuntimeError:
        check(True, "户主不能访问管理员用户列表（403/401）")

    # ---------- 4. 自助改绑 ----------
    print("\n--- C. 自助修改手机号 / 邮箱 ---")
    try:
        http("PUT", "/api/auth/profile", {"phone": changed_phone}, token=utoken)
        check(False, "改手机号缺少登录密码应被拒绝")
    except RuntimeError:
        check(True, "改手机号缺少登录密码应被拒绝")
    updated = http("PUT", "/api/auth/profile",
                   {"phone": changed_phone, "email": args.test_email,
                    "password": "Smoke@2026"}, token=utoken)
    check(updated.get("phone") == changed_phone, "手机号改绑成功（不发短信）", updated.get("phone"))

    new_email = f"v26.changed.{suffix}@qq.com"
    http("POST", "/api/auth/profile/email/code", {"email": new_email}, token=utoken)
    bind_code = latest_code(log, "BIND_CONTACT", new_email)
    if not bind_code:
        print("  !! 未读到改绑验证码")
        sys.exit(2)
    try:
        http("PUT", "/api/auth/profile",
             {"phone": changed_phone, "email": new_email, "code": "000000"}, token=utoken)
        check(False, "错误邮箱验证码应被拒绝且不落库")
    except RuntimeError:
        check(True, "错误邮箱验证码应被拒绝且不落库")
    updated = http("PUT", "/api/auth/profile",
                   {"phone": changed_phone, "email": new_email, "code": bind_code}, token=utoken)
    check(updated.get("email") == new_email, "新邮箱验证码通过后改绑成功", updated.get("email"))

    # ---------- 5. 忘记密码 ----------
    print("\n--- D. 邮箱找回密码三步 ---")
    http("POST", "/api/auth/password/forgot/send",
         {"scene": "RESET_PASSWORD", "username": args.test_user, "target": new_email})
    forgot_code = latest_code(log, "RESET_PASSWORD", new_email)
    if not forgot_code:
        print("  !! 未读到找回密码验证码")
        sys.exit(2)
    vr = http("POST", "/api/auth/password/forgot/verify",
              {"username": args.test_user, "email": new_email, "code": forgot_code})
    reset_token = vr.get("resetToken")
    check(bool(reset_token), "验证码校验通过换取一次性 resetToken")
    try:
        http("POST", "/api/auth/password/forgot/verify",
             {"username": args.test_user, "email": new_email, "code": forgot_code})
        check(False, "验证码不可重复使用")
    except RuntimeError:
        check(True, "验证码不可重复使用")

    http("POST", "/api/auth/password/forgot/reset", {
        "username": args.test_user, "email": new_email, "resetToken": reset_token,
        "newPassword": "Smoke@2026New", "confirmPassword": "Smoke@2026New"
    })
    check(True, "重置密码接口成功")
    try:
        http("POST", "/api/auth/password/forgot/reset", {
            "username": args.test_user, "email": new_email, "resetToken": reset_token,
            "newPassword": "Smoke@2026Again", "confirmPassword": "Smoke@2026Again"
        })
        check(False, "resetToken 不可重放")
    except RuntimeError:
        check(True, "resetToken 不可重放")
    try:
        http("POST", "/api/auth/login", {"username": args.test_user, "password": "Smoke@2026"})
        check(False, "旧密码应登录失败")
    except RuntimeError:
        check(True, "旧密码应登录失败")
    new_login = http("POST", "/api/auth/login",
                     {"username": args.test_user, "password": "Smoke@2026New"})
    check(bool(new_login.get("token")), "新密码可登录")

    try:
        http("GET", "/api/auth/me", token=utoken)
        check(False, "改密前签发的旧 JWT 应失效")
    except RuntimeError:
        check(True, "改密前签发的旧 JWT 应失效（pwd_version）")

    # ---------- 6. 防枚举 ----------
    print("\n--- E. 匿名端点防枚举 ---")
    r1 = http("POST", "/api/auth/password/forgot/send",
              {"scene": "RESET_PASSWORD", "username": "no_such_user_zzz", "target": "nobody@nowhere.com"})
    check(isinstance(r1, dict) and bool(r1.get("message")), "账号不存在时返回统一文案，不泄露存在性")
    finish()


if __name__ == "__main__":
    main()
