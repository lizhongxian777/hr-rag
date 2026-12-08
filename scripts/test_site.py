#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""本地爬虫测试站点：用于验证逐页明细的 SAVED / TOO_SHORT / HTTP_ERROR / ROBOTS_DENY 四类结果。

    python scripts/test_site.py 8099

页面设计：
    /index.html        正常页（>200 字），链出四个子页
    /detail-a.html     正常页
    /detail-b.html     正常页
    /short.html        正文过短（<200 字）
    /missing.html      404
    /blocked.html      robots.txt Disallow
    /robots.txt        Disallow: /blocked
"""
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse

LONG = ("卫生间防水施工要点：防水层应从地面延伸至墙面，淋浴区高度不低于1800mm，"
        "其他墙面不低于300mm；基层应平整、无空鼓、无起砂，阴阳角做成圆弧形。"
        "涂膜施工宜分三遍进行，每遍涂刷方向相互垂直，待上一遍表干后再施工下一遍。"
        "防水层完工后必须做24小时闭水试验，蓄水深度不低于20mm，楼下无渗漏为合格。"
        "管道根部、地漏周边应加铺附加层，附加层宽度不小于200mm。") * 2

PAGES = {
    "/index.html": """<html><head><title>家装工艺索引</title></head><body>
<h1>家装工艺索引</h1><p>%s</p>
<ul>
  <li><a href="/detail-a.html">防水施工详解</a></li>
  <li><a href="/detail-b.html">闭水试验标准</a></li>
  <li><a href="/short.html">一句话说明</a></li>
  <li><a href="/missing.html">已删除的页面</a></li>
  <li><a href="/blocked.html">禁止抓取的页面</a></li>
</ul></body></html>""" % LONG,
    "/detail-a.html": "<html><head><title>防水施工详解</title></head><body><p>%s</p></body></html>" % LONG,
    "/detail-b.html": "<html><head><title>闭水试验标准</title></head><body><p>%s</p></body></html>" % LONG,
    "/short.html": "<html><head><title>一句话说明</title></head><body><p>墙面找平后再做防水。</p></body></html>",
    "/robots.txt": "User-agent: *\nDisallow: /blocked\n",
}

HITS = []


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        path = urlparse(self.path).path
        HITS.append(path)
        print("GET %s" % path, flush=True)
        if path in PAGES:
            body = PAGES[path].encode("utf-8")
            ctype = "text/plain; charset=utf-8" if path.endswith(".txt") else "text/html; charset=utf-8"
            self.send_response(200)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        else:
            body = b"<html><body><h1>404 Not Found</h1></body></html>"
            self.send_response(404)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    def log_message(self, fmt, *args):
        pass


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8099
    print("测试站点启动: http://127.0.0.1:%d/index.html" % port, flush=True)
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()
