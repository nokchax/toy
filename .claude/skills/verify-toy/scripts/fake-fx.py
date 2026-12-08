#!/usr/bin/env python3
"""verify-toy 용 가짜 환율 서버 (Frankfurter 응답 모양). 127.0.0.1 에만 연다.

사용: fake-fx.py <port> <요청 기록 파일> [KRW 환율, 기본 1400]
GET /v1/<날짜>?base=USD&symbols=KRW → {"amount":1.0,"base":"USD","date":"<날짜>","rates":{"KRW":1400.0}}
받은 요청은 한 줄씩 기록 파일에 남긴다 (앱이 외부 대신 여기로 왔다는 증거).
"""
import json
import re
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import parse_qs, urlparse

PORT = int(sys.argv[1])
LOG = sys.argv[2]
RATE = float(sys.argv[3]) if len(sys.argv) > 3 else 1400.0


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        url = urlparse(self.path)
        with open(LOG, "a", encoding="utf-8") as f:
            f.write(f"GET {self.path}\n")
        m = re.fullmatch(r"/v1/(\d{4}-\d{2}-\d{2})", url.path)
        base = parse_qs(url.query).get("base", [""])[0]
        if not m or not base:
            self.send_response(404)
            self.end_headers()
            return
        body = json.dumps({"amount": 1.0, "base": base, "date": m.group(1), "rates": {"KRW": RATE}}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


HTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
