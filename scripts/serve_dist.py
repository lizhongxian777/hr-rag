#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
serve_dist.py — 发布包专用静态服务器（仅用 Python 标准库）

用途：
  托管 frontend/dist（构建好的前端），并把 /api/* 反向代理到本机后端 8080。
  前端使用 hash 路由（/#/xxx），因此静态服务器无需 SPA rewrite。

为什么需要它：
  发布包里已经附带 frontend/dist，不要求使用者安装 Node/npm；
  但前端 API 基址是 /api，直接 python -m http.server 会把请求打到 5173 而失败，
  所以这里加了一层带 SSE 流式转发的代理。

用法：
  python scripts/serve_dist.py [port] [backend_port]
  python scripts/serve_dist.py 5173 8080
"""
import http.client
import http.server
import os
import socketserver
import sys

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 5173
BACKEND_PORT = int(sys.argv[2]) if len(sys.argv) > 2 else 8080

ROOT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "frontend", "dist"))
if not os.path.isdir(ROOT):
    sys.stderr.write("[ERROR] frontend/dist not found: %s\n" % ROOT)
    sys.stderr.write("        Run: cd frontend && npm ci && npm run build\n")
    sys.exit(1)

HOP_HEADERS = {
    "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
    "te", "trailer", "transfer-encoding", "upgrade", "host", "content-length",
}


class ReleaseHandler(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=ROOT, **kwargs)

    def log_message(self, fmt, *args):
        # 只记录非静态资源请求，避免刷屏
        if "/api/" in (self.path or ""):
            super().log_message(fmt, *args)

    def _proxy(self, method):
        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length) if length else None
        headers = {k: v for k, v in self.headers.items() if k.lower() not in HOP_HEADERS}
        conn = http.client.HTTPConnection("127.0.0.1", BACKEND_PORT, timeout=200)
        try:
            conn.request(method, self.path, body=body, headers=headers)
            resp = conn.getresponse()
            self.send_response(resp.status, resp.reason)
            for key, value in resp.getheaders():
                if key.lower() not in HOP_HEADERS:
                    self.send_header(key, value)
            self.end_headers()
            # SSE / 大响应：边读边写，立即 flush，保证打字机效果
            if resp.chunked:
                while True:
                    chunk = resp.read(4096)
                    if not chunk:
                        break
                    self.wfile.write(chunk)
                    self.wfile.flush()
            else:
                while True:
                    chunk = resp.read(8192)
                    if not chunk:
                        break
                    self.wfile.write(chunk)
                    self.wfile.flush()
        except Exception as exc:  # noqa: BLE001 - 发布脚本需要对等降级
            msg = ("Backend unavailable: %s" % exc).encode("utf-8")
            self.send_response(502)
            self.send_header("Content-Type", "text/plain; charset=utf-8")
            self.send_header("Content-Length", str(len(msg)))
            self.end_headers()
            self.wfile.write(msg)
        finally:
            conn.close()

    def do_GET(self):
        if self.path.startswith("/api/"):
            self._proxy("GET")
        else:
            super().do_GET()

    def do_POST(self):
        if self.path.startswith("/api/"):
            self._proxy("POST")
        else:
            self.send_error(405)

    def do_PUT(self):
        if self.path.startswith("/api/"):
            self._proxy("PUT")
        else:
            self.send_error(405)

    def do_DELETE(self):
        if self.path.startswith("/api/"):
            self._proxy("DELETE")
        else:
            self.send_error(405)

    def do_PATCH(self):
        if self.path.startswith("/api/"):
            self._proxy("PATCH")
        else:
            self.send_error(405)


class ReusableServer(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True


if __name__ == "__main__":
    print("=== HR-RAG release server ===")
    print("  frontend : http://localhost:%d/#/login" % PORT)
    print("  proxy    : /api/* -> http://127.0.0.1:%d" % BACKEND_PORT)
    print("  dist     : %s" % ROOT)
    ReusableServer(("0.0.0.0", PORT), ReleaseHandler).serve_forever()
