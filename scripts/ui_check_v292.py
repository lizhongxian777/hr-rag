#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
V2.9.2 真实渲染校验（无头 Edge CDP，纯标准库，无需任何凭据字面量）。

验证目标：
  1. 商家需求趋势看板：7 张 ECharts 图全部渲染、样本量充足、无「样本量不足」告警；
  2. 业主端商城：商品卡片主图真实加载成功（naturalWidth > 0 且走本地 /products/）；
  3. 全程零 JS 运行时异常。

登录一律走产品自身的演示入口（点击页面按钮），脚本不保存、不构造任何账号口令。
"""
import base64
import json
import os
import re
import socket
import struct
import sys
import time
import urllib.request
from urllib.parse import urlparse

CDP_PORT = 9224
FRONT = "http://127.0.0.1:5173"
results = []


def check(name, ok, detail=""):
    results.append((name, bool(ok), detail))
    print(("PASS " if ok else "FAIL ") + name + ((" -> " + str(detail)[:150]) if detail else ""), flush=True)


def http_json(path):
    with urllib.request.urlopen("http://127.0.0.1:%d%s" % (CDP_PORT, path), timeout=5) as r:
        return json.loads(r.read().decode())


class CDP:
    def __init__(self, ws_url):
        u = urlparse(ws_url)
        self.sock = socket.create_connection((u.hostname, u.port), timeout=10)
        key = base64.b64encode(os.urandom(16)).decode()
        req = ("GET %s HTTP/1.1\r\nHost: %s:%d\r\nUpgrade: websocket\r\n"
               "Connection: Upgrade\r\nSec-WebSocket-Key: %s\r\n"
               "Sec-WebSocket-Version: 13\r\n\r\n" % (u.path, u.hostname, u.port, key))
        self.sock.sendall(req.encode())
        buf = b""
        while b"\r\n\r\n" not in buf:
            buf += self.sock.recv(4096)
        head, self.buf = buf.split(b"\r\n\r\n", 1)
        if b"101" not in head.split(b"\r\n", 1)[0]:
            raise RuntimeError("websocket handshake failed")
        self.mid = 0
        self.events = []

    def _send(self, obj):
        data = json.dumps(obj, ensure_ascii=False).encode()
        mask = os.urandom(4)
        n = len(data)
        hdr = bytearray([0x81])
        if n < 126:
            hdr.append(0x80 | n)
        elif n < 65536:
            hdr.append(0x80 | 126)
            hdr += struct.pack(">H", n)
        else:
            hdr.append(0x80 | 127)
            hdr += struct.pack(">Q", n)
        masked = bytes(b ^ mask[i % 4] for i, b in enumerate(data))
        self.sock.sendall(bytes(hdr) + mask + masked)

    def _exact(self, n):
        while len(self.buf) < n:
            chunk = self.sock.recv(65536)
            if not chunk:
                raise EOFError("socket closed")
            self.buf += chunk
        out, self.buf = self.buf[:n], self.buf[n:]
        return out

    def _recv(self):
        while True:
            b0, b1 = self._exact(2)
            ln = b1 & 0x7F
            if ln == 126:
                ln = struct.unpack(">H", self._exact(2))[0]
            elif ln == 127:
                ln = struct.unpack(">Q", self._exact(8))[0]
            mk = self._exact(4) if (b1 & 0x80) else None
            payload = self._exact(ln)
            if mk:
                payload = bytes(b ^ mk[i % 4] for i, b in enumerate(payload))
            opcode = b0 & 0x0F
            if opcode == 0x8:
                raise EOFError("closed by peer")
            if opcode == 0x9:
                continue
            if opcode in (0x1, 0x2):
                return json.loads(payload.decode("utf-8", "replace"))

    def call(self, method, params=None, timeout=25):
        self.mid += 1
        mid = self.mid
        self._send({"id": mid, "method": method, "params": params or {}})
        deadline = time.time() + timeout
        while time.time() < deadline:
            self.sock.settimeout(max(1, deadline - time.time()))
            msg = self._recv()
            if msg.get("id") == mid:
                return msg
            if "method" in msg:
                self.events.append(msg)
        raise TimeoutError(method)

    def js(self, expr):
        r = self.call("Runtime.evaluate", {
            "expression": expr, "returnByValue": True, "awaitPromise": True
        })
        out = r.get("result", {})
        if "exceptionDetails" in out:
            return {"__js_error": str(out["exceptionDetails"])[:200]}
        return out.get("result", {}).get("value")

    def goto(self, hash_path, wait_text=None, timeout=30):
        # 用 CDP 显式导航：Edge 首次运行的 edge:// 内部页会拒绝 location.href 赋值
        self.call("Page.navigate", {"url": FRONT + "/#" + hash_path}, timeout=20)
        end = time.time() + timeout
        last = None
        while time.time() < end:
            time.sleep(0.6)
            last = self.js("document.body ? document.body.innerText.slice(0,4000) : ''")
            if isinstance(last, str) and (wait_text is None or wait_text in last):
                return last
        return last


def wait_js(cdp, expr, predicate, timeout=30, interval=0.6):
    end = time.time() + timeout
    last = None
    while time.time() < end:
        try:
            last = cdp.js(expr)
        except Exception:
            pass
        try:
            if predicate(last):
                return last
        except Exception:
            pass
        time.sleep(interval)
    return last


CLICK = """
(function (needles, excludes) {
  var all = Array.prototype.slice.call(document.querySelectorAll('button,a,div,span,.el-button,.el-tag'));
  var hit = null;
  for (var i = 0; i < all.length; i++) {
    var e = all[i], t = (e.textContent || '').trim();
    if (!t || t.length > 90) continue;
    var ok = needles.every(function (n) { return t.indexOf(n) >= 0; });
    if (ok && excludes.every(function (n) { return t.indexOf(n) < 0; })) hit = e;
  }
  if (hit) { hit.click(); return 'clicked:' + (hit.textContent || '').trim().slice(0, 50); }
  return 'not-found';
})(%s, %s)
"""


def main():
    page = None
    for _ in range(30):
        try:
            tabs = http_json("/json/list")
            # 跳过 edge:// 内部页（首次运行/同步提示），只挑可导航的普通标签
            page = next((t for t in tabs if t.get("type") == "page"
                         and not str(t.get("url", "")).startswith("edge://")), None)
            if page:
                break
        except Exception:
            pass
        time.sleep(0.5)
    if not page:
        print("FATAL: no devtools page target", flush=True)
        return 1

    c = CDP(page["webSocketDebuggerUrl"])
    c.call("Page.enable")
    c.call("Runtime.enable")
    c.call("Page.addScriptToEvaluateOnNewDocument", {
        "source": "window.__errs=[];window.addEventListener('error',function(e){window.__errs.push(String(e.message))});"
                  "window.addEventListener('unhandledrejection',function(e){window.__errs.push(String(e.reason))});"
    })

    # ---------- ① 商家一键演示账号 -> 需求趋势看板 ----------
    c.goto("/login", "演示账号")
    r = c.js(CLICK % (json.dumps(["入驻商家", "merchant"]), json.dumps([])))
    check("登录页存在可点击的 merchant 演示入口", isinstance(r, str) and r.startswith("clicked"), r)

    landed = wait_js(c, "location.hash + '|' + (document.body ? document.body.innerText.slice(0,600) : '')",
                     lambda v: isinstance(v, str) and "/merchant" in v, timeout=30)
    check("点击后进入商家端", isinstance(landed, str) and "/merchant" in landed, str(landed)[:110])

    c.goto("/merchant/dashboard", "需求趋势看板")
    canvas = wait_js(c, "document.querySelectorAll('canvas').length",
                     lambda v: isinstance(v, int) and v >= 7, timeout=35)
    check("看板 7 张图表全部渲染（canvas >= 7）", isinstance(canvas, int) and canvas >= 7, "canvas=%s" % canvas)

    text = c.js("document.body ? document.body.innerText.slice(0,3000) : ''")
    m = re.search(r"样本量\s*(\d+)", str(text))
    sample = int(m.group(1)) if m else 0
    check("样本量充足（>= 5）", sample >= 5, "sampleSize=%d" % sample)
    check("无「样本量不足」告警", "样本量不足" not in str(text))
    check("无「暂不渲染统计图表」提示", "暂不渲染统计图表" not in str(text))

    cards = c.js("Array.prototype.slice.call(document.querySelectorAll('.card-title')).map(function(e){return e.innerText.trim()})")
    check("7 个图表卡片标题齐全", isinstance(cards, list) and len(cards) >= 7, str(cards)[:150])

    # ---------- ② 业主演示账号 -> 商城图片 ----------
    c.js("localStorage.clear(); sessionStorage.clear(); 1")
    c.goto("/login", "演示账号")
    r2 = c.js(CLICK % (json.dumps(["业主", "owner"]), json.dumps([])))
    check("业主演示账号可点击填充", isinstance(r2, str) and r2.startswith("clicked"), r2)
    time.sleep(0.5)
    r3 = c.js(CLICK % (json.dumps(["登录"]), json.dumps(["商家", "入驻", "忘记", "注册"])))
    check("登录按钮可点击", isinstance(r3, str) and r3.startswith("clicked"), r3)

    owner = wait_js(c, "location.hash + '|' + (document.body ? document.body.innerText.slice(0,500) : '')",
                    lambda v: isinstance(v, str) and "/login" not in v, timeout=30)
    check("业主端登录成功", isinstance(owner, str) and "/login" not in owner, str(owner)[:110])

    c.goto("/mall", "入驻商家商品区")
    imgs = wait_js(c, """
        (function(){
          var a = Array.prototype.slice.call(document.querySelectorAll('.product-card img'));
          return a.map(function(i){return {src:(i.getAttribute('src')||'').slice(0,90), w:i.naturalWidth, h:i.naturalHeight}});
        })()
    """, lambda v: isinstance(v, list) and len(v) >= 6 and all(x.get("w", 0) > 0 for x in v), timeout=35)
    ok_imgs = isinstance(imgs, list) and len(imgs) >= 6 and all(x.get("w", 0) > 0 for x in imgs)
    check("商城商品主图真实加载成功（naturalWidth > 0）", ok_imgs, str(imgs)[:220])
    local_imgs = isinstance(imgs, list) and all(str(x.get("src", "")).startswith("/products/") for x in imgs)
    check("主图全部走本地 /products/ 静态资源", local_imgs,
          "local=%d/%d" % (sum(1 for x in (imgs or []) if str(x.get("src", "")).startswith("/products/")), len(imgs or [])))

    errs = c.js("window.__errs || []")
    check("全程零 JS 运行时异常", isinstance(errs, list) and len(errs) == 0, str(errs)[:180])

    passed = sum(1 for _, ok, _ in results if ok)
    print("\nRESULT %d/%d" % (passed, len(results)), flush=True)
    return 0 if passed == len(results) else 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as e:
        print("FATAL: %r" % (e,), flush=True)
        sys.exit(1)
