# -*- coding: utf-8 -*-
"""
V2.9 前端真实渲染校验（无头 Edge + CDP，仅 Python 标准库）。

前置：前端 dev server 在 5173、后端在 8080；
并用如下命令启动无头 Edge（调试端口 9223）：
  msedge.exe --headless=new --disable-gpu --no-sandbox ^
             --remote-debugging-port=9223 --user-data-dir=<临时目录> about:blank

脚本会：
  1. 渲染登录页，确认 merchant 一键入口可见；
  2. 注入业主登录态，渲染双区域商城、站内商品详情、私信页；
  3. 注入商家登录态，渲染商家端业主咨询页；
  4. 收集 console / 页面异常，任何运行时错误都判失败。
"""
import base64
import json
import os
import socket
import struct
import sys
import time
import urllib.request

APP = "http://127.0.0.1:5173"
API = "http://127.0.0.1:8080/api"
CDP = "http://127.0.0.1:9223"
PASSED = []
FAILED = []
ERRORS = []


def check(cond, name, detail=""):
    if cond:
        PASSED.append(name)
        print(f"  [OK] {name}" + (f" | {detail}" if detail else ""))
    else:
        FAILED.append(name)
        print(f"  [FAIL] {name} | {detail}")


def api_login(username, password="123456"):
    req = urllib.request.Request(API + "/auth/login", method="POST",
                                 data=json.dumps({"username": username, "password": password}).encode(),
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=20) as r:
        return json.loads(r.read().decode())["data"]


# ---------------- 极简 WebSocket 客户端（CDP 用） ----------------
def ws_connect(url):
    rest = url.split("://", 1)[1]
    hostport, path = rest.split("/", 1)
    host, port = hostport.split(":")
    s = socket.create_connection((host, int(port)), timeout=10)
    key = base64.b64encode(os.urandom(16)).decode()
    handshake = (f"GET /{path} HTTP/1.1\r\nHost: {hostport}\r\nUpgrade: websocket\r\n"
                 f"Connection: Upgrade\r\nSec-WebSocket-Key: {key}\r\n"
                 f"Sec-WebSocket-Version: 13\r\n\r\n")
    s.sendall(handshake.encode())
    buf = b""
    while b"\r\n\r\n" not in buf:
        buf += s.recv(4096)
    if b"101" not in buf.split(b"\r\n", 1)[0]:
        raise RuntimeError("WebSocket 握手失败: " + buf[:200].decode(errors="ignore"))
    return s


def readn(s, n):
    buf = b""
    while len(buf) < n:
        chunk = s.recv(n - len(buf))
        if not chunk:
            raise EOFError
        buf += chunk
    return buf


def ws_send(s, obj):
    data = json.dumps(obj, ensure_ascii=False).encode()
    head = bytearray([0x81])
    n = len(data)
    if n < 126:
        head.append(0x80 | n)
    elif n < 65536:
        head.append(0x80 | 126)
        head += struct.pack(">H", n)
    else:
        head.append(0x80 | 127)
        head += struct.pack(">Q", n)
    mask = os.urandom(4)
    head += mask
    s.sendall(bytes(head) + bytes(b ^ mask[i % 4] for i, b in enumerate(data)))


def ws_recv(s):
    h = readn(s, 2)
    length = h[1] & 0x7F
    if length == 126:
        length = struct.unpack(">H", readn(s, 2))[0]
    elif length == 127:
        length = struct.unpack(">Q", readn(s, 8))[0]
    payload = readn(s, length)
    return json.loads(payload.decode(errors="ignore")) if payload else {}


class Cdp:
    def __init__(self, s):
        self.s = s
        self.seq = 0
        self.events = []

    def collect(self, msg):
        method = msg.get("method", "")
        if method == "Runtime.exceptionThrown":
            desc = msg.get("params", {}).get("exceptionDetails", {})
            ERRORS.append("exception: " + str(desc.get("text")) + " " +
                          str(desc.get("exception", {}).get("description", ""))[:300])
        elif method == "Log.entryAdded":
            e = msg.get("params", {}).get("entry", {})
            if e.get("level") in ("error", "warning") and "favicon" not in e.get("text", ""):
                ERRORS.append("log: " + e.get("text", "")[:300])
        elif method == "Runtime.consoleAPICalled" and msg.get("params", {}).get("type") == "error":
            args = msg.get("params", {}).get("args", [])
            ERRORS.append("console: " + " ".join(str(a.get("value", a.get("description", ""))) for a in args)[:300])

    def cmd(self, method, params=None):
        self.seq += 1
        seq = self.seq
        ws_send(self.s, {"id": seq, "method": method, "params": params or {}})
        while True:
            msg = ws_recv(self.s)
            if msg.get("id") == seq:
                return msg
            self.collect(msg)

    def pump(self, seconds):
        end = time.time() + seconds
        self.s.settimeout(0.25)
        while time.time() < end:
            try:
                self.collect(ws_recv(self.s))
            except socket.timeout:
                continue
            except Exception:
                break
        self.s.settimeout(10)

    def eval(self, expr):
        msg = self.cmd("Runtime.evaluate", {"expression": expr, "returnByValue": True,
                                            "awaitPromise": True})
        return (msg.get("result") or {}).get("result", {}).get("value")

    def text(self):
        return self.eval("document.body.innerText || ''") or ""

    def goto(self, hash_path):
        self.eval(f"location.href = '{APP}/#/{hash_path}'")
        self.pump(4)


def main():
    print("=== V2.9 前端真实渲染校验（无头 Edge / CDP） ===\n")
    targets = json.loads(urllib.request.urlopen(CDP + "/json/list", timeout=10).read().decode())
    page = next((t for t in targets if t.get("type") == "page"), None)
    if not page:
        print("未找到 Edge 调试页面，请先启动 headless Edge")
        return 2
    c = Cdp(ws_connect(page["webSocketDebuggerUrl"]))
    c.cmd("Page.enable")
    c.cmd("Runtime.enable")
    c.cmd("Log.enable")

    print("[1] 登录页 merchant 演示账号")
    c.cmd("Page.navigate", {"url": APP + "/#/login"})
    c.pump(4)
    login_text = c.text()
    check("点击进入商家端" in login_text and "入驻商家" in login_text,
          "登录页渲染出「入驻商家 · 点击进入商家端」入口",
          f"len={len(login_text)}")
    check("演示账号" in login_text, "原有演示账号区仍在")

    owner = api_login("owner")
    merchant = api_login("merchant")

    def inject(data):
        c.eval("localStorage.setItem('hr_rag_token', " + json.dumps(data["token"]) + ");"
               "localStorage.setItem('hr_rag_user', " + json.dumps(json.dumps(data["user"], ensure_ascii=False)) + ");"
               "true")

    print("\n[2] 业主端：双区域商城")
    inject(owner)
    c.cmd("Page.reload", {"ignoreCache": True})
    c.pump(5)
    c.goto("mall")
    mall_text = c.text()
    check("平台商品区" in mall_text and "入驻商家商品区" in mall_text,
          "商城两个区域均已渲染", f"len={len(mall_text)}")
    check("淘宝" in mall_text and "搜索平台商品" in mall_text,
          "平台商品区展示来源平台与搜索入口")
    check("联系商家" in mall_text and "站内资料" in mall_text,
          "商家商品区提供联系商家与站内详情入口")
    check("查看详情" in mall_text or "前往" in mall_text,
          "商品卡片「查看详情」按钮可见")

    print("\n[3] 业主端：站内商品详情终点")
    c.goto("mall/product/1")
    detail_text = c.text()
    check("商品详细介绍" in detail_text and "规格 / 基础信息" in detail_text,
          "站内详情终点展示基础信息与详细介绍", f"len={len(detail_text)}")
    check("联系商家" in detail_text or "发起一对一会话" in detail_text,
          "详情页提供发起会话入口")

    print("\n[4] 业主端：我的私信")
    c.goto("messages")
    msg_text = c.text()
    check("我的私信" in msg_text and "会话列表" in msg_text,
          "业主私信页渲染会话列表与消息区", f"len={len(msg_text)}")

    print("\n[5] 商家端：业主咨询")
    inject(merchant)
    c.cmd("Page.reload", {"ignoreCache": True})
    c.pump(5)
    c.goto("merchant/messages")
    m_text = c.text()
    check("业主咨询" in m_text and "会话列表" in m_text,
          "商家端业主咨询页渲染成功", f"len={len(m_text)}")
    check("商家身份隔离" in m_text or "只能看到" in m_text,
          "商家端明确标注会话隔离范围")

    print("\n[6] 运行时错误")
    c.pump(1)
    real_errors = [e for e in ERRORS if "favicon" not in e and "net::ERR" not in e
                   and "Failed to load resource" not in e]
    check(not real_errors, "页面无 JS 运行时异常 / console error",
          "; ".join(real_errors[:3]) if real_errors else "0 errors")

    print(f"\n=== 结果：{len(PASSED)} 通过 / {len(FAILED)} 失败 ===")
    for name in FAILED:
        print("  - " + name)
    return 0 if not FAILED else 1


if __name__ == "__main__":
    sys.exit(main())
