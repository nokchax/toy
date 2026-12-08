#!/usr/bin/env python3
"""verify-toy 용 가짜 구글 캘린더 (Calendar API v3 events 응답 모양 + 서비스 계정 토큰). 127.0.0.1 에만 연다.

사용: fake-gcal.py <port> <요청 기록 파일> <캘린더 id>
POST /token                                   → {"access_token":"verify-fake-token","expires_in":3600}
GET  /calendar/v3/calendars/<캘린더 id>/events → 한국 시간 오늘 기준 고정 일정 (지난 날 · 오늘 · 앞으로), timeMin ~ timeMax 에 걸친 것만
그 밖의 캘린더(공휴일 캘린더 등)는 빈 목록. 받은 요청은 한 줄씩 기록 파일에 남긴다 (앱이 구글 대신 여기로 왔다는 증거).
읽기만 한다: 일정 추가 · 수정 · 삭제(POST · PATCH · DELETE events)는 405.
"""
import json
import re
import sys
from datetime import date, datetime, timedelta
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import parse_qs, unquote, urlparse
from zoneinfo import ZoneInfo

PORT = int(sys.argv[1])
LOG = sys.argv[2]
CALENDAR_ID = sys.argv[3]
SEOUL = ZoneInfo("Asia/Seoul")


def timed(eid, title, day, start, end, location=None):
    return {"id": eid, "summary": title, "location": location, "status": "confirmed",
            "start": {"dateTime": f"{day}T{start}:00+09:00"}, "end": {"dateTime": f"{day}T{end}:00+09:00"}}


def all_day(eid, title, first, last):
    # 구글은 하루 종일 일정의 끝을 다음 날(포함하지 않음)로 준다
    return {"id": eid, "summary": title, "status": "confirmed",
            "start": {"date": str(first)}, "end": {"date": str(last + timedelta(days=1))}}


def events(today):
    d = lambda n: today + timedelta(days=n)  # noqa: E731
    return [
        timed("v1", "치과", d(-6), "15:00", "16:00", "강남"),
        timed("v2", "회식", d(-3), "19:00", "21:00"),
        all_day("v3", "출장", d(-1), d(0)),
        timed("v4", "점심 약속", d(0), "12:00", "13:00"),
        timed("v5", "공연", d(3), "19:30", "21:30", "예술의전당"),
        all_day("v6", "휴가", d(10), d(11)),
    ]


def span(e):
    """일정이 걸친 [시작, 끝) 을 날짜로 (범위 비교용)"""
    s, t = e["start"], e["end"]
    if "date" in s:
        return date.fromisoformat(s["date"]), date.fromisoformat(t["date"])
    return datetime.fromisoformat(s["dateTime"]).date(), datetime.fromisoformat(t["dateTime"]).date() + timedelta(days=1)


def day_of(rfc3339):
    return datetime.fromisoformat(rfc3339.replace("Z", "+00:00")).astimezone(SEOUL).date()


class Handler(BaseHTTPRequestHandler):
    def record(self):
        with open(LOG, "a", encoding="utf-8") as f:
            f.write(f"{self.command} {self.path}\n")

    def reply(self, code, body=None):
        data = json.dumps(body).encode() if body is not None else b""
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        self.record()
        self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if urlparse(self.path).path == "/token":
            self.reply(200, {"access_token": "verify-fake-token", "token_type": "Bearer", "expires_in": 3600})
        else:
            self.reply(405, {"error": "verify fake calendar is read-only"})

    def do_GET(self):
        self.record()
        url = urlparse(self.path)
        m = re.fullmatch(r"/calendar/v3/calendars/([^/]+)/events", url.path)
        if not m:
            self.reply(404, {"error": "not found"})
            return
        if unquote(m.group(1)) != CALENDAR_ID:
            self.reply(200, {"items": []})
            return
        q = parse_qs(url.query)
        lo, hi = day_of(q["timeMin"][0]), day_of(q["timeMax"][0])
        today = datetime.now(SEOUL).date()
        items = [e for e in events(today) if span(e)[0] < hi and span(e)[1] > lo]
        self.reply(200, {"items": items})

    def do_PATCH(self):
        self.record()
        self.reply(405, {"error": "verify fake calendar is read-only"})

    do_DELETE = do_PATCH

    def log_message(self, *args):
        pass


HTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
