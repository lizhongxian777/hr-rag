"""一次性探针：抓取 Spring AI 实际发出的请求体，用于核对 DeepSeek 兼容性。"""
import json
import os
import tempfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LOG = os.path.join(tempfile.gettempdir(), "sniff.log")


class H(BaseHTTPRequestHandler):
    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(n) if n else b""
        if not raw:
            # chunked
            data = b""
            while True:
                line = self.rfile.readline().strip()
                if not line:
                    break
                size = int(line, 16)
                if size == 0:
                    self.rfile.readline()
                    break
                data += self.rfile.read(size)
                self.rfile.readline()
            raw = data
        with open(LOG, "a", encoding="utf-8") as f:
            f.write(self.path + "\n")
            f.write(json.dumps(json.loads(raw or b"{}"), ensure_ascii=False, indent=2) + "\n----\n")
        if self.path.endswith("/embeddings"):
            body = {"object": "list", "model": "x", "data": [{"object": "embedding", "index": 0,
                    "embedding": [0.1] * 1024}], "usage": {"prompt_tokens": 1, "total_tokens": 1}}
        else:
            body = {"id": "sniff", "object": "chat.completion", "model": "deepseek-chat",
                    "choices": [{"index": 0, "finish_reason": "stop",
                                 "message": {"role": "assistant", "content": "探针回答 [1]"}}],
                    "usage": {"prompt_tokens": 10, "completion_tokens": 5, "total_tokens": 15}}
        out = json.dumps(body).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(out)))
        self.end_headers()
        self.wfile.write(out)

    def log_message(self, *a):
        pass


ThreadingHTTPServer(("127.0.0.1", 8124), H).serve_forever()
