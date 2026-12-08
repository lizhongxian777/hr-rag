#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Qdrant Lite —— Qdrant REST API 的最小兼容实现（仅用于本机开发/答辩演示）。

背景：Qdrant 官方只提供 Docker 镜像。若开发机没有运行 Docker Desktop，
整个"向量召回"通道就无法参与，混合检索会退化成本地 BM25，演示效果与论文
里描述的"双路召回 + RRF 融合 + 重排"不符。

本脚本实现 QdrantClient 实际用到的 6 个端点，行为与 Qdrant 保持一致：
    GET  /collections                         列出集合
    GET  /collections/{name}                  集合信息（不存在返回 404）
    PUT  /collections/{name}                  创建集合
    PUT  /collections/{name}/points?wait=true 批量写入
    POST /collections/{name}/points/search    相似度检索
    POST /collections/{name}/points/delete    按 id 或 filter 删除
    POST /collections/{name}/points/count     统计向量数

存储：内存 dict + JSON 文件持久化（默认 data/qdrant_lite.json），重启不丢向量。
距离：仅实现 Cosine（项目固定使用余弦相似度）。
性能：单机万级向量、暴力扫描，毫秒级返回，足够课程/毕设演示。

用法：
    python scripts/qdrant_lite.py 6333
"""

import json
import math
import os
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

STATE_LOCK = threading.RLock()
DB_PATH = None
# {collection_name: {"size": 1024, "distance": "Cosine", "points": {id: {"vector": [...], "payload": {...}}}}}
STORE = {}


# --------------------------------------------------------------------------- #
#  持久化
# --------------------------------------------------------------------------- #
def load_store():
    global STORE
    if DB_PATH and os.path.exists(DB_PATH):
        try:
            with open(DB_PATH, "r", encoding="utf-8") as f:
                STORE = json.load(f)
            total = sum(len(c.get("points") or {}) for c in STORE.values())
            print("[qdrant-lite] 已加载 %d 个集合 / %d 个向量 <- %s" % (len(STORE), total, DB_PATH))
        except Exception as e:  # 文件损坏不应导致服务起不来
            print("[qdrant-lite] 状态文件读取失败，将以空库启动: %s" % e)
            STORE = {}


def save_store():
    if not DB_PATH:
        return
    tmp = DB_PATH + ".tmp"
    try:
        os.makedirs(os.path.dirname(DB_PATH) or ".", exist_ok=True)
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(STORE, f, ensure_ascii=False)
        os.replace(tmp, DB_PATH)
    except Exception as e:
        print("[qdrant-lite] 状态落盘失败: %s" % e)


# --------------------------------------------------------------------------- #
#  工具
# --------------------------------------------------------------------------- #
def cosine(a, b):
    if not a or not b or len(a) != len(b):
        return 0.0
    dot = na = nb = 0.0
    for x, y in zip(a, b):
        dot += x * y
        na += x * x
        nb += y * y
    if na == 0 or nb == 0:
        return 0.0
    return dot / (math.sqrt(na) * math.sqrt(nb))


def same_value(a, b):
    """payload 里的数字与 JSON 里可能以 int/str 两种形态出现，做宽松比较。"""
    if a == b:
        return True
    try:
        return float(a) == float(b)
    except (TypeError, ValueError):
        return str(a) == str(b)


def match_filter(payload, flt):
    """支持项目用到的 {"must":[{"key":..., "match":{"value":...}}]} 形式。"""
    if not flt:
        return True
    for cond in flt.get("must") or []:
        key = cond.get("key")
        want = (cond.get("match") or {}).get("value")
        if not same_value((payload or {}).get(key), want):
            return False
    return True


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    # ---------------- 基础响应 ----------------
    def _send(self, obj, code=200):
        raw = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def _ok(self, result):
        self._send({"result": result, "status": "ok", "time": 0.0})

    def _err(self, msg, code=400):
        self._send({"status": {"error": msg}}, code)

    def log_message(self, fmt, *args):
        # 默认会为每个请求打一行，向量化时刷屏；只在出错时输出
        pass

    # ---------------- 请求体（兼容 chunked） ----------------
    def _body(self):
        if (self.headers.get("Transfer-Encoding") or "").lower() == "chunked":
            chunks = []
            while True:
                line = self.rfile.readline().strip()
                if not line:
                    break
                try:
                    size = int(line.split(b";")[0], 16)
                except ValueError:
                    break
                if size == 0:
                    self.rfile.readline()
                    break
                chunks.append(self.rfile.read(size))
                self.rfile.readline()  # 每块末尾的 CRLF
            raw = b"".join(chunks)
        else:
            length = int(self.headers.get("Content-Length") or 0)
            raw = self.rfile.read(length) if length else b""
        if not raw:
            return {}
        try:
            return json.loads(raw.decode("utf-8"))
        except json.JSONDecodeError:
            return {}

    def _parts(self):
        path = self.path.split("?")[0]
        return [p for p in path.split("/") if p]

    # ---------------- 路由 ----------------
    def do_GET(self):
        parts = self._parts()
        with STATE_LOCK:
            if parts == ["collections"]:
                return self._ok({"collections": [{"name": n} for n in STORE]})
            if len(parts) == 2 and parts[0] == "collections":
                name = parts[1]
                col = STORE.get(name)
                if col is None:
                    return self._err("Collection `%s` doesn't exist!" % name, 404)
                return self._ok({
                    "status": "green",
                    "points_count": len(col["points"]),
                    "vectors_count": len(col["points"]),
                    "config": {"params": {"vectors": {
                        "size": col.get("size"), "distance": col.get("distance", "Cosine")}}},
                })
            if parts in (["healthz"], [""], []):
                return self._send({"title": "qdrant - vector search engine", "version": "lite"})
        return self._err("Not found: %s" % self.path, 404)

    def do_PUT(self):
        parts = self._parts()
        body = self._body()

        if len(parts) == 2 and parts[0] == "collections":
            name = parts[1]
            vectors = (body or {}).get("vectors") or {}
            size = vectors.get("size") or body.get("size") or 0
            with STATE_LOCK:
                if name in STORE:
                    return self._ok(True)
                STORE[name] = {"size": int(size or 0),
                               "distance": vectors.get("distance", "Cosine"),
                               "points": {}}
                save_store()
            print("[qdrant-lite] 创建集合 %s (size=%s, distance=%s)"
                  % (name, size, vectors.get("distance", "Cosine")))
            return self._ok(True)

        if len(parts) == 3 and parts[0] == "collections" and parts[2] == "points":
            name = parts[1]
            points = (body or {}).get("points") or []
            with STATE_LOCK:
                col = STORE.get(name)
                if col is None:  # 与 Qdrant 一致：集合不存在即报错，但这里顺手补建更友好
                    col = STORE[name] = {"size": 0, "distance": "Cosine", "points": {}}
                if not col.get("size") and points:
                    col["size"] = len(points[0].get("vector") or [])
                for p in points:
                    pid = str(p.get("id"))
                    col["points"][pid] = {"vector": p.get("vector") or [],
                                          "payload": p.get("payload") or {}}
                save_store()
            return self._ok({"operation_id": 0, "status": "completed"})

        return self._err("Not found: %s" % self.path, 404)

    def do_POST(self):
        parts = self._parts()
        body = self._body()
        if len(parts) != 4 or parts[0] != "collections":
            return self._err("Not found: %s" % self.path, 404)
        name, action = parts[1], parts[3]

        with STATE_LOCK:
            col = STORE.get(name)
            if col is None:
                if action == "count":
                    return self._ok({"count": 0})
                return self._err("Collection `%s` doesn't exist!" % name, 404)

            # ---------------- 检索 ----------------
            if action == "search":
                vector = body.get("vector") or []
                limit = int(body.get("limit") or 10)
                threshold = body.get("score_threshold")
                with_payload = body.get("with_payload", True)
                scored = []
                for pid, item in col["points"].items():
                    s = cosine(vector, item["vector"])
                    if threshold is not None and s < float(threshold):
                        continue
                    hit = {"id": pid, "score": s}
                    if with_payload:
                        hit["payload"] = item["payload"]
                    scored.append(hit)
                scored.sort(key=lambda x: x["score"], reverse=True)
                return self._ok(scored[:limit])

            # ---------------- 删除 ----------------
            if action == "delete":
                ids = body.get("points")
                removed = 0
                if ids:
                    for pid in ids:
                        if col["points"].pop(str(pid), None) is not None:
                            removed += 1
                else:
                    flt = body.get("filter")
                    for pid in [k for k, v in col["points"].items()
                                if match_filter(v.get("payload"), flt)]:
                        col["points"].pop(pid, None)
                        removed += 1
                if removed:
                    save_store()
                return self._ok({"operation_id": 0, "status": "completed"})

            # ---------------- 统计 ----------------
            if action == "count":
                # 官方 Qdrant 支持按 payload filter 精确计数，这里补齐同语义，
                # 否则管理端"按文档核对入库"会把全局点数误当成单篇点数。
                flt = body.get("filter")
                if flt:
                    n = sum(1 for item in col["points"].values()
                            if match_filter(item.get("payload"), flt))
                else:
                    n = len(col["points"])
                return self._ok({"count": n})

        return self._err("Not found: %s" % self.path, 404)


def main():
    global DB_PATH
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 6333
    base = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    DB_PATH = os.path.join(base, "backend", "data", "qdrant_lite.json")
    load_store()
    server = ThreadingHTTPServer(("0.0.0.0", port), Handler)
    print("[qdrant-lite] listening on http://127.0.0.1:%d  (storage=%s)" % (port, DB_PATH))
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n[qdrant-lite] bye")
    finally:
        save_store()


if __name__ == "__main__":
    main()
