#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""本地 AI 桩服务：在没有 Qwen Key / BGE 服务时，让 RAG 生成链路可以端到端跑通。

同时兼容三件事（都是项目里真实调用的接口）：
    POST /v1/chat/completions   OpenAI 兼容对话（Spring AI 使用）
    POST /v1/embeddings         OpenAI 兼容向量（app.embedding.base-url 指向本服务 /v1）
    POST /rerank                Xinference 风格重排（app.rerank.base-url 指向本服务根路径）

只用于**开发和答辩演示**：生成的答案是模板拼装，不代表真实模型质量。
启动： python scripts/mock_ai.py 8100
"""
import json
import re
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DIM = 1024


def embed(text):
    """把文本压成一个确定性的 1024 维向量：字符哈希累加后归一化。
    同一段文本永远得到同一个向量，能模拟"相近文本向量接近"的基本性质。"""
    vec = [0.0] * DIM
    for i, ch in enumerate(text):
        vec[(ord(ch) * 31 + i) % DIM] += 1.0
    norm = sum(v * v for v in vec) ** 0.5 or 1.0
    return [v / norm for v in vec]


BLOCK_RE = re.compile(r"\[(\d+)\] 《([^》]*)》(?:（([^）]*)）)?\n(.*?)(?=\n\[\d+\] 《|\n【用户问题】)", re.S)


def fake_answer(user_prompt):
    """按注入的参考资料拼答案：引用真实检索到的条文，并带上 [n] 标注。

    这样做的好处是：即使没有真模型，返回内容也确实来自知识库，
    能看出检索是否命中、引用序号是否与溯源面板对得上。
    """
    blocks = [(m.group(1), m.group(2), m.group(3) or "", " ".join(m.group(4).split()))
              for m in BLOCK_RE.finditer(user_prompt)]
    if not blocks:
        return "资料不足，无法回答。"
    blocks.sort(key=lambda b: int(b[0]))
    top = blocks[0]
    cited = "".join("[%s]" % b[0] for b in blocks[:3])
    body = top[3]
    if len(body) > 220:
        body = body[:220] + "……"
    extra = ""
    if len(blocks) > 1:
        second = blocks[1][3]
        extra = "\n补充（见 [%s]）：%s" % (blocks[1][0], second[:120] + ("……" if len(second) > 120 else ""))
    return ("依据《%s》%s的相关条文%s，要点如下：\n%s%s\n\n"
            "以上内容摘自知识库检索到的原文，如需更精确的取值请回查所引条文原句。"
            % (top[1], top[2], cited, body, extra))


class Handler(BaseHTTPRequestHandler):
    def _read_body(self):
        """兼容 chunked 传输：Spring 的 RestClient 默认不发送 Content-Length。"""
        te = (self.headers.get("Transfer-Encoding") or "").lower()
        if "chunked" in te:
            chunks = []
            while True:
                line = self.rfile.readline().strip()
                if not line:
                    continue
                size = int(line.split(b";")[0], 16)
                if size == 0:
                    self.rfile.readline()
                    break
                chunks.append(self.rfile.read(size))
                self.rfile.readline()
            return b"".join(chunks)
        return self.rfile.read(int(self.headers.get("Content-Length") or 0))

    def _json(self, obj, code=200):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        path = self.path.split("?")[0]
        body = self._read_body()
        try:
            payload = json.loads(body.decode("utf-8") or "{}")
        except json.JSONDecodeError:
            payload = {}
        if not isinstance(payload, dict):
            payload = {} if path.endswith("/rerank") else {"input": payload}

        if path.endswith("/chat/completions"):
            messages = payload.get("messages") or []
            user = next((m.get("content", "") for m in reversed(messages) if m.get("role") == "user"), "")
            answer = fake_answer(user)
            print("CHAT  prompt=%d字 -> 引用%s" % (len(user), re.findall(r"\[(\d+)\]", answer)), flush=True)
            return self._json({
                "id": "mock-%d" % id(payload),
                "object": "chat.completion",
                "model": payload.get("model", "mock-model"),
                "choices": [{"index": 0, "finish_reason": "stop",
                             "message": {"role": "assistant", "content": answer}}],
                "usage": {"prompt_tokens": max(1, len(user) // 2),
                          "completion_tokens": max(1, len(answer) // 2),
                          "total_tokens": max(2, (len(user) + len(answer)) // 2)},
            })

        if path.endswith("/embeddings"):
            inputs = payload.get("input")
            if isinstance(inputs, str):
                inputs = [inputs]
            data = [{"object": "embedding", "index": i, "embedding": embed(t)}
                    for i, t in enumerate(inputs or [])]
            print("EMBED %d 段文本" % len(data), flush=True)
            if not data:
                print("      未解析到 input，body 前 200 字节: %r" % body[:200], flush=True)
            return self._json({"object": "list", "model": payload.get("model", "bge-m3"),
                               "data": data, "usage": {"prompt_tokens": 0, "total_tokens": 0}})

        if path.endswith("/rerank"):
            query = payload.get("query", "")
            docs = payload.get("documents") or []
            q_terms = set(query)
            results = []
            for i, doc in enumerate(docs):
                overlap = len(q_terms & set(doc))
                results.append({"index": i, "relevance_score": round(overlap / (len(q_terms) or 1), 4)})
            results.sort(key=lambda x: -x["relevance_score"])
            print("RERANK %d 篇" % len(docs), flush=True)
            return self._json({"results": results})

        self._json({"error": "not found: " + path}, 404)

    def do_GET(self):
        if self.path.startswith("/health"):
            return self._json({"status": "UP", "service": "mock-ai"})
        self._json({"error": "not found"}, 404)

    def log_message(self, fmt, *args):
        pass


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8100
    print("AI 桩服务启动: http://127.0.0.1:%d" % port, flush=True)
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()
