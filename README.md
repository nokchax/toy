# toy

등록한 페이지를 주기적으로 크롤해서, 조건에 맞는 새 항목이 생기면 텔레그램으로 알려주는 봇.
텔레그램 봇 외에 REST API · MCP(api)와 웹 페이지(web)로도 크롤을 다룬다.

Kotlin 2.4 · Spring Boot 4.1 · JDK 25 · MySQL 8 (로컬은 H2) · telegrambots 10 (long polling) · Spring AI MCP 서버 2.0 · Anthropic Java SDK 3 (가계부 답 해석, bot 만)

## 앱

네 앱은 따로 실행 · 배포되고 DB 로만 이어진다.

| 앱 | 하는 일 | 포트 |
|---|---|---|
| `bot` | 텔레그램 메시지 수신 · 명령 처리 · 발송. **텔레그램으로 보내는 유일한 앱** | 없음 |
| `crawler` | 주기 크롤 실행. 결과와 알림을 DB 에 저장 | 없음 |
| `api` | 크롤 REST API (`/api/crawls`) · MCP 서버 (`/mcp`). API 키 필요, 외부 비공개 | 8090 |
| `web` | 가계부(`/ledger`, 첫 화면: 한 달 합계 · 월별 막대 · 분류별(누르면 소분류 비율, 스위치로 그 소분류를 통계에서 뺌. 이 브라우저에만 저장) · 결제 목록) · 캘린더(`/calendar`: 한 달 달력 · 날짜별 일정) · 습관(`/habits`: 습관별 잔디(화면 폭만큼 최근 주) · 최근 1년 달성률 · 연속, 등록 · 수정 · 삭제 폼) · 할 일(`/todos`: 추가 · 동그라미를 눌러 완료 · 되돌리기 · 글을 눌러 고치기) · 크롤(`/crawls` 목록 · 상세) 웹 페이지 (로그인 필요, 휴대폰에서 좌우로 밀어 탭 이동), 결제 알림 수신 `/hook/notifications` (키 필요). 리버스 프록시로 외부 공개 | 8080 |
| `browser` | 계속 떠 있는 원격 브라우저 (`selenium/standalone-chromium`). 앱이 아니라 compose 서비스 | 4444 (127.0.0.1) |

## 흐름

```
(A) 명령 · API   bot /cr add … · api REST · MCP ─▶ CrawlService ─▶ DB 에 설정 저장 (+ 지금 보이는 항목을 기준값으로)
(B) 주기 실행     crawler 매분 ─▶ 실행할 크롤 선점 ─▶ 가져오기 → 뽑기 → 거르기 → 새 항목 판별 ─▶ 알림 발행 (+ 값 추이)
(C) 알림 발송     각 앱 ─(커밋 뒤 kafka toy.notifications)─▶ bot ─▶ TelegramSender ─▶ 텔레그램 → 결과를 알림 큐에 저장
                 kafka 발행 실패 → 알림 큐에 PENDING ─▶ bot 5초마다 재시도
(D) 가계부 수신   폰 결제 알림 ─(MacroDroid)─▶ web /hook/notifications ─▶ LedgerIngestService ─▶ 원문 저장 → 파싱 → 가맹점 · 결제 · 질문
(E) 가계부 질문   bot 5초마다 ─▶ 질문 발송 (버튼: 최근 답 · 건너뛰기 · 안 묻기) ─▶ 답장 · 글 ─▶ 답 원문 저장
(F) 답 해석       bot 10초마다 ─▶ 답 ─(Claude)─▶ 품목 · 분류 ─▶ 질문 메시지를 품목으로 바꿈. 질문 없이 보낸 지출은 수동 결제로
```

- 다른 앱은 알림을 `Notifier` 로 kafka 에 발행하기만 하고 발송은 bot 만 한다. 텔레그램 라이브러리도 `bot` 모듈에만 있다.
- 알림은 업무 트랜잭션이 커밋된 뒤에 발행한다. 발행이 2초 안에 성공하지 않으면 보내는 쪽이 알림 큐(`notification_messages`)에 PENDING 으로 쌓는다.
- bot 은 보낸 결과(SENT · 재시도 PENDING · FAILED)를 알림 큐에 저장한 뒤 kafka offset 을 커밋한다. 발송 뒤 저장 전에 bot 이 죽으면 한 번 더 갈 수 있다.
- 발송이 실패하면 알림 큐에 남아 1, 2, 4 … 분 간격으로 다시 보낸다.
- 크롤이 연속 5번 실패하면 끄고 알린다.
- 값 추이를 켠 크롤은 실행할 때마다 필터를 통과한 첫 항목의 숫자(가격 등)를 `crawl_values` 에 남긴다. 값이 그대로여도 남기고, 숫자가 없으면(품절 등) 원문만 남긴다. 실패한 실행은 남기지 않는다. 그래프는 web 크롤 상세에서 본다.
- DB 의 불린 컬럼은 `'TRUE'` / `'FALSE'` 문자열로 저장한다 (`BooleanTextConverter`, `varchar(5)` + check 제약).
- 가져오기는 크롤마다 고른다. 기본은 `HTTP`(Jsoup, HTML 만), `BROWSER` 는 `browser` 컨테이너에 붙어 JS 가 그린 뒤의 HTML 을 받는다.
  - 브라우저는 계속 떠 있고 요청마다 세션(탭)만 열고 닫는다. 앱을 배포해도 브라우저는 그대로다.
  - 크롤의 selector 에 걸리는 요소가 나타날 때까지 최대 10초 기다린다.
  - 가져오는 방법을 바꾸면 바꾼 방법으로 다시 가져와 지금 보이는 항목을 기준값으로 잡는다 (바꾼 직후 기존 항목이 몰려 알림되지 않게).
- 모든 앱이 시작할 때 Flyway 마이그레이션을 돌린다 (DB 락으로 동시 실행을 막는다). 일부 앱만 새로 배포해도 된다.

## 모듈

| 모듈 | 종류 | 내용 |
|---|---|---|
| `common` | 라이브러리 | Entity · Repository · Flyway 마이그레이션 (`db/migration`) · 공통 설정 `toy-common.yaml`, 가계부 로직 (`common/ledger`), 크롤 엔진 (`FetcherRouter` → `HttpFetcher` · `BrowserFetcher` → `Extractor` → 필터 → `CrawlResultRecorder`), `CrawlClaimer`, `CrawlService` |
| `bot` | 앱 | 텔레그램 수신 (`TelegramBot`), 명령어 (`@BotCommand` / `@SubCommand`, 나눈 핸들러는 `@SubCommandsOf`), 발송 (`TelegramSender`, `NotificationDispatcher`), 가계부 질문 (`LedgerQuestionDispatcher`, `LedgerHandler` 와 주제별 `Ledger*Handler`, `LedgerAnswerHandler` 와 `*Answerer`), 답 해석 (`LedgerInterpretJob`, `ClaudeAnswerInterpreter`) |
| `crawler` | 앱 | `CrawlScheduler` |
| `api` | 앱 | `CrawlApiController` · `LedgerApiController` (REST), `CrawlTools` · `HabitTools` · `TodoTools` · `Ledger*Tools` (MCP 도구, 가계부는 주제마다 클래스 하나), `ApiKeyFilter` |
| `web` | 앱 | `HomeController` · `CrawlPageController` · `LedgerPageController` · `CalendarPageController` · `HabitPageController` · `TodoPageController` + Thymeleaf 템플릿, `ThemePageController` (`/theme`: 테마 6개 미리보기 · 고르기, 브라우저 localStorage 에 저장), `swipe.js` (좌우로 밀어 탭 이동, 휴대폰에서는 양옆 탭을 미리 그려 둠), `manifest.json` · `sw.js` · `pwa.js` (홈 화면에 앱으로 추가, 상태 표시줄 색을 테마에 맞춤. 캐시는 쓰지 않음), `CalendarEvents` (캘린더 일정 미리 받기: 1분 지나면 보여 주면서 뒤에서 새로, 30분 지나면 기다림), `ValueChart` (값 추이 SVG), `SecurityConfig` (네이버 로그인, 허용한 회원 id 만) · `LoginController`, `HookController` · `HookKeyFilter` (결제 알림 수신) |

크롤 엔진 · 서비스(`com.nokchax.toy.crawl`)는 `common` 에 있고 bot · crawler · api 가 함께 쓴다 (봇의 `/cr test` · `/cr run` 은 봇이 직접 가져온다).

## 명령어

```
/cr test <url> <selector> [-fetch browser]      저장하지 않고 미리보기
/cr add <이름> <url> <selector> [-cron 10m] [-mode new|changed|always] [-xpath] [-fetch http|browser]
/cr list · /cr show <id>
/cr filter <id> add contains 특가               조건: contains, not_contains, equals, not_equals,
/cr filter <id> add regex "특가|핫딜"                   starts_with, ends_with, regex
/cr filter <id> add contains /event/ -field url
/cr filter <id> del <번호>
/cr cron <id> 30m                               10m · 1h · "*/10 * * * *" · "0 0 9 * * *"
/cr mode <id> new|changed|always
/cr fetch <id> http|browser                     가져오는 방법 변경
/cr track <id> on|off                           값 추이 저장. 켜면 지금 읽은 숫자를 보여준다
/cr values <id>                                 최근 값 10개 · 최저 · 최고
/cr on|off|run|history|del <id>

/lg                                             오늘 · 이번 주 · 이번 달 합계, 답을 기다리는 결제 (가계부 질문)
/lg sum                                         요약: 오늘 · 이번 주 · 이번 달, 지난달 같은 기간 대비, 이번 달 분류별 비중
/lg month [last|2026-11|11]                     한 달 결산: 합계 · 하루 평균 · 지난달 대비 · 분류별 · 많이 쓴 곳 (매달 1일 9시에 지난달 것을 보낸다)
/lg list [일수]                                  이번 달 결제 · 합계 · 분류별 소계 · 품목 (일수를 주면 최근 며칠)
/lg cat                                         분류 목록 (대분류 > 소분류)
/lg cat add <대분류> [소분류] · del <대분류> [소분류]  분류 추가 · 삭제 (지운 분류의 품목은 옮긴다)
/lg add <글>                                    카드 알림 없는 지출 직접 기록 (/lg add 점심 김치찌개 9000원)
/lg cancel · uncancel <결제 id>                  취소로 표시 · 되돌리기 (카드 취소 문자가 안 왔을 때)
/lg edit <결제 id> 가게|수단 <값>               가게(사용처) · 결제수단 고치기 (수단 - 는 지우기)
/lg reask <결제 id>                              그 결제를 다시 묻기
/lg q [ASKED|ANSWERED|SKIPPED…]                  질문과 답 최근 20건
/lg raw [FAILED|IGNORED…]                        폰에서 받은 알림 원문 최근 10건
/lg rawadd [-at "12-03 06:00"] [-app 앱] <글>     폰이 못 보낸 알림 원문 넣기
/lg wd [add <받는쪽> <분류> [-name 이름] | rm <받는쪽>]  은행 출금을 결제로 넣을 상대 (전세대출 이자 · 월세 등)
/lg tpl [del <템플릿 id>]                          알림 템플릿 목록 · 필터 · 답을 기다리는 새 형식 초안, 템플릿 지우기
/lg filter [SENDER|SENDER_EXCLUDE [앱,앱…]]          템플릿 앞의 보낸 앱 필터 (받는 앱만 · 거르는 앱). 앱을 비우면 필터를 지운다
/lg tplok · tplno <초안 id>                         새 알림 형식 초안 추가 · 무시 (보통은 봇이 물을 때 버튼으로)
/lg tag                                         태그 목록 (여행처럼 결제를 묶어 보기) · 이름 · 기간 · 합계
/lg tag <태그> [날짜|날짜~날짜]                    보고서: 합계 · 분류별 · 날짜별 · 결제. 기간을 주면 그 기간 결제와 앞으로 들어올 결제에 붙인다 (/lg tag 공주여행 12/5~12/7)
/lg tag add · rm <결제 id> <태그> · del <태그>       결제 하나 붙이기 · 떼기, 태그 지우기 (결제는 그대로)
질문 메시지에 답장 · 그냥 글 보내기                  그 결제에 답 기록 (답장 안 하면 가장 최근 질문, 질문 아닌 메시지에 답장하면 답으로 기록 안 함)
영수증 · 주문 화면 사진 보내기                      사진에서 품목을 읽어 그 결제에 기록 (질문이 없으면 수동 결제로)

/cal [날짜|날짜~날짜]                            구글 캘린더 일정 (없으면 오늘부터 7일). 날짜: 오늘 · 내일 · 12/24 · 2026-12-24
/cal find <검색어>                               오늘부터 92일 일정에서 찾기
/cal add <날짜[~날짜]> [시각[-시각]] <제목>         등록. 시각이 없으면 하루 종일, 끝이 없으면 1시간 (/cal add 내일 15:00 치과)
/cal mv <id> <날짜> [시각[-시각]]                  옮기기. 시각을 안 주면 원래 시각, 끝을 안 주면 원래 길이
/cal rename <id> <제목> · /cal del <id>           제목 바꾸기 · 지우기 (묻지 않고 바로. 목록의 🗑 버튼도 같다)
/hb                                             오늘 할 습관 (상태 · 완료 버튼) + 이번 주에 채울 수 있는 습관
/hb add <이름> <일정> [알림 제시간. 이름에 띄어쓰기 가능 (/hb add 아침 운동 평일 07:00, 따옴표로 감싸도 됨)|10분전|없음]      습관 등록 (/hb add 운동 월수금 19:00, /hb add 공부 평일 21:00 주말 10:00). 알림 기본 제시간
/hb edit <습관> 일정|알림|이름 <값> · /hb del <습관>  바꾸기 · 지우기 (기록도 지움, 한 번 더 묻는다)
/hb done <습관> [코멘트] · skip · undo · memo       완료 (할 시각 전에도) · 오늘은 쉼 · 되돌리기 · 코멘트
/hb list · /hb stat <습관> [주 수]                  습관 목록 · 최근 기록 (잔디 · 달성률 · 연속)
/hb pause <습관> · /hb resume <습관>                당분간 쉬기 (알림 없음, 못한 날 · 달성률에서 빠짐) · 오늘부터 다시

/td                                             할 일 목록 (날짜 없음). 할 일마다 완료 버튼
/td add <할 일>                                  할 일 추가 (/td add 우유 사기)
/td done <할 일> · /td undo [id]                  완료 (id · 내용 · 내용 일부) · 되돌리기 (id 가 없으면 가장 최근에 완료한 것)
```

- 일정 id 는 목록에 보이는 앞 6글자(`[6p6l5s]`)를 쓴다 (지난 30일 ~ 앞으로 61일 일정에서 찾는다).
- MCP 도구와 명령어는 짝으로 둔다 (크롤 `/cr` ↔ `*_crawl*`, 가계부 `/lg` ↔ `ledger_*`, 캘린더 `/cal` ↔ `calendar_*`, 할 일 `/td` ↔ `todo_*`). 짝이 없는 것: 운영 전용 도구(`order_browser_*`, `reprocess_ledger`, `app_logs`)와 버튼 전용 명령(`/lg agentok` 등).

- 필터는 번호 순서대로 **모두** 통과해야 남는다 (AND). OR 은 `regex "a|b"`.
- 알림 모드: `new` 처음 보는 항목 · `changed` 결과가 바뀌면 · `always` 실행할 때마다.
- 값 추이는 항목 글자에서 처음 나오는 숫자를 읽는다 (`2,249,000원` → 2249000). `10% 할인 2,249,000원` 처럼 다른 숫자가 앞에 있으면 selector 를 숫자 부분만 고르게 한다.
- 가져오기: `http` (기본) · `browser` JS 로 내용을 그리는 페이지용. 느리고 무거우니 http 로 안 보일 때만 쓴다.

## api 앱 (REST API · MCP)

모든 요청에 `Authorization: Bearer <TOY_INTERNAL_API_KEY>` (또는 `X-Api-Key`) 가 필요하다. `/health` 만 예외.

```
GET    /api/crawls                    목록
GET    /api/crawls/{id}               상세
GET    /api/crawls/{id}/history       최근 실행 기록
GET    /api/crawls/{id}/values?days=30  값 추이 (days 없으면 전체, 최대 5000개)
POST   /api/crawls/preview            {"url", "selector", "selectorType"?, "fetchMethod"?}  저장하지 않고 미리보기
POST   /api/crawls                    {"name", "url", "selector", "selectorType"?, "cron"?, "notifyMode"?, "fetchMethod"?}
POST   /api/crawls/{id}/run           지금 실행 (알림은 bot 이 보낸다)
PUT    /api/crawls/{id}/active        {"active": true|false}
PUT    /api/crawls/{id}/cron          {"cron": "1h"}
PUT    /api/crawls/{id}/mode          {"notifyMode": "NEW_ITEMS"|"CHANGED"|"ALWAYS"}
PUT    /api/crawls/{id}/track-value   {"trackValue": true|false}  켜면 지금 읽은 값을 함께 준다
PUT    /api/crawls/{id}/fetch-method  {"fetchMethod": "HTTP"|"BROWSER"}
POST   /api/crawls/{id}/filters       {"op": "contains", "pattern": "특가", "field"?: "TEXT"|"URL"}
DELETE /api/crawls/{id}/filters/{seq}
DELETE /api/crawls/{id}

GET    /api/ledger/raw-messages?status=FAILED  받은 알림 원문 최근 100개 (status 없으면 전체)
GET    /api/ledger/transactions?days=30        결제 · 질문 상태 · 답 (최대 500개)
GET    /api/ledger/questions?status=ANSWERED   질문과 답 최근 100개
GET    /api/ledger/summary                     오늘 · 이번 주 · 이번 달 합계, 지난달 같은 기간, 분류별
GET    /api/ledger/month?month=2026-11         한 달 결산 (없으면 이번 달)
POST   /api/ledger/reprocess                   PARSED 가 아닌 원문을 지금 파서로 다시 처리
PATCH  /api/ledger/transactions/{id}           결제의 가게 · 결제수단 고치기 ({"merchant": "...", "paymentMethod": "..."}, 넘긴 것만)
```

MCP 도구 (Streamable HTTP, `POST /mcp`): `list_crawls` · `get_crawl` · `crawl_history` · `preview_crawl` · `register_crawl` · `run_crawl` · `set_crawl_active` · `change_crawl_cron` · `change_crawl_fetch_method` · `set_crawl_track_value` · `crawl_values` · `add_crawl_filter` · `remove_crawl_filter` · `change_crawl_notify_mode` · `delete_crawl` · 가계부 `ledger_raw_messages` · `ledger_transactions` · `ledger_questions` · `ledger_summary` · `ledger_month_report` · `reprocess_ledger` · 고치기 `ledger_categories` · `ledger_recategorize` · `ledger_edit_payment` · `ledger_update_items` · `ledger_cancel_transaction` · `ledger_restore_transaction` · `ledger_delete_transaction` · `ledger_restore_deleted` · `ledger_add_raw_message` · 알림 템플릿 `ledger_templates` · `ledger_add_template` · `ledger_delete_template` · `ledger_answer_template` · `ledger_set_filter` · 출금 `ledger_withdrawals` · `ledger_record_withdrawals` · `ledger_stop_withdrawals` · `ledger_reask` · `ledger_skip_question` · `ledger_never_ask` · `ledger_add_category` · `ledger_delete_category` · 태그 `ledger_tags` · `ledger_tag_report` · `ledger_create_tag` · `ledger_tag_transaction` · `ledger_untag_transaction` · `ledger_delete_tag` · 로그 `app_logs` (OpenSearch 검색: 앱 · 레벨 · 결제 id · 요청 id · 검색어 · 기간) · 구글 캘린더 `calendar_list` · `calendar_add` · `calendar_update` · `calendar_delete` · 습관 `habit_list` · `habit_today` · `habit_history` · `habit_add` · `habit_update` · `habit_delete` · `habit_check` · `habit_pause` · `habit_resume` · 할 일 `todo_list` · `todo_add` · `todo_edit` · `todo_done` · `todo_undo` · 주문내역 준비 `order_browser_login` · `order_browser_close` · `order_browser_open` (페이지가 부른 데이터 요청 주소 포함) · `order_browser_get` (그 주소를 GET 으로 읽기)

```sh
# Claude Code 에 등록 (로컬 실행 기준)
claude mcp add --transport http toy http://localhost:8090/mcp --header "Authorization: Bearer <TOY_INTERNAL_API_KEY>"
# NAS 에 붙을 때 (집 안 네트워크, NAS .env 에 TOY_INTERNAL_BIND_IP=<NAS 내부망 IP>)
claude mcp add --transport http toy http://<NAS 내부망 IP>:8090/mcp --header "Authorization: Bearer <TOY_INTERNAL_API_KEY>"
```

- NAS 의 api 는 기본으로 `127.0.0.1` 에만 열린다. `TOY_INTERNAL_BIND_IP` 를 넣으면 그 주소로 열린다. 공유기 포트포워딩은 하지 않으므로 밖에서는 닿지 않는다.
- 내부망 안에서도 평문 HTTP 라 API 키가 그대로 오간다. 집 밖에서 쓰려면 VPN(Tailscale 등)을 따로 둔다.

api · web 은 `TOY_OWNER_CHAT_ID` 의 크롤을 다룬다. 봇에서 쓰는 내 chat id 와 같게 두면 봇 · API · 웹이 같은 크롤을 본다.

## 구글 캘린더

봇에 "내일 3시 치과 잡아줘", "이번 주 일정 뭐 있어?", "치과 4시로 옮겨줘", "치과 지워줘" 처럼 쓰면 claude-agent 가 MCP `calendar_*` 도구로 처리한다. 같은 일을 `/cal` 명령으로도 할 수 있다 (claude-agent 가 없어도 된다).

- 코드는 `common/calendar` (bot · api 가 함께 쓴다. RestClient 가 없는 crawler 에서는 뜨지 않는다).

- 캘린더 하나(기본 캘린더)만 다룬다. DB 에는 저장하지 않고 구글 캘린더가 원본이다.
- 조회(웹 · `/cal` · `calendar_list`)에는 구글 공개 공휴일 캘린더의 대한민국 공휴일 · 기념일을 섞는다 (`holiday`: PUBLIC 쉬는 날 · OBSERVANCE 기념일, 고칠 수 없음). 법정 공휴일 캘린더(`ko.south_korea.official#holiday…`)에 있는 날이 빨간 날. 한 해씩 하루 동안 기억하고, 못 불러오면 공휴일 없이 일정만 보여 준다. 캘린더 id 는 `toy.calendar.holiday-calendar-id` · `official-holiday-calendar-id`.
- 시각은 한국 시간. 날짜만 말하면 하루 종일 일정. 끝을 말하지 않으면 1시간.
- 알림은 넣지 않는다 → 캘린더의 기본 알림이 그대로 온다.
- 조회 · 등록 · 고치기 · 지우기 모두 묻지 않고 바로 한다. 잘못 지운 일정은 구글 캘린더 휴지통에서 30일 안에 되살린다.
- 호출은 `api_call_logs` 에 남는다 (provider `GOOGLE_CALENDAR`, operation `events.list` 등. 토큰 발급 호출은 남기지 않는다).
- 인증: 서비스 계정 (JWT → access token, 1시간 캐시). 개인 OAuth 와 달리 refresh token 만료가 없다.

설정 (한 번):

1. Google Cloud 콘솔에서 프로젝트를 고르고 **Google Calendar API** 를 사용 설정한다.
2. IAM → 서비스 계정 만들기 (역할 없음) → 키 → JSON 키 추가 → 내려받기.
3. 구글 캘린더 웹 → 내 캘린더 설정 → 특정 사용자와 공유 → 서비스 계정 이메일(`...@...iam.gserviceaccount.com`)을 **일정 변경** 권한으로 추가.
4. NAS `.env` 에 넣고 api 를 배포(재시작)한다.

```sh
TOY_GOOGLE_CALENDAR_ID=<기본 캘린더면 구글 계정 이메일>
TOY_GOOGLE_SERVICE_ACCOUNT_KEY=<base64 < key.json | tr -d '\n' 의 결과>
```

둘 중 하나라도 비어 있으면 api 는 그대로 뜨고 캘린더 도구만 "설정이 없다" 고 거절한다. 내려받은 키 파일은 넣은 뒤 지운다.

## 습관

운동 · 공부 · 약처럼 정한 요일 · 시각에 하는 일을 알리고, 했는지 남긴다. 봇 `/hb`, MCP `habit_*`, 말로 ("운동 했어", "어제 약 먹었어") 모두 된다.

- 코드는 `common/habit` (`HabitService`, 일정 글 `HabitScheduleText`), 봇 `bot/habit` (`/hb`, `HabitReminderJob`), MCP `HabitTools`.
- 일정: 요일마다 시각 하나 (`월수금 19:00`, 요일을 안 주면 매일). 하루 여러 번은 습관을 나눠 등록한다 (나중에 늘릴 수 있게 `habit_schedules` 를 요일 · 시각 줄로 둔다).
- 알림: 할 시각(기본) 또는 N분 전에 `✅ 완료` · `⏭ 오늘은 쉼` 버튼과 함께. 이미 완료했으면 보내지 않고, 봇이 늦게 떠서 2시간이 지난 알림은 보내지 않는다.
  알림에 답장하면 그 글을 코멘트로 달고, 안 했으면 완료로 남긴다.
- 기록: 해야 하는 날마다 완료 · 쉼을 남긴다. 못한 날은 저장하지 않고 계산한다 (날이 지났는데 기록이 없음). 쉼은 못한 것과 따로 센다 (연속이 끊기지 않는다).
- 쉬기: `/hb pause` · `habit_pause` 로 습관을 당분간 쉬고 `/hb resume` · `habit_resume` 으로 오늘부터 다시 한다. 쉬는 기간은 `habit_pauses` 에 기간마다 한 줄로 남아 여러 번 쉬어도 된다.
  쉬는 날은 해야 하는 날로 치지 않는다: 알림 · 오늘 습관 · 저녁 정리에 나오지 않고, 못한 날 · 달성률 분모에서 빠진다. 기록에는 쉬는 기간(`PAUSED`)으로 보이고, 연속은 쉬는 기간을 건너뛰어 이어진다.
  `habit_pause` 에 지난 날을 주면 그 날부터 쉰 것으로 친다 (그동안 남긴 완료 · 쉼은 그대로). 오늘 쉬기 시작한 것을 다시 시작하면 쉰 기록 없이 되돌린다.
- 그 주 안에 채우기: 매일 하는 습관이 아니면 놓친 날을 그 주(월요일 시작) 남은 날에 해서 채울 수 있다. 완료는 오늘 할 몫이 먼저, 없거나 이미 했으면 이번 주에 놓친 가장 이른 날을 채운다.
- 저녁 정리: 매일 `toy.habit.recap-time` (기본 19:00) 에 그 시각까지 안 한 오늘 습관과 이번 주에 채울 수 있는 습관을 완료 버튼과 함께 보낸다 (없으면 보내지 않는다).
- 웹 `/habits`: 습관마다 잔디 (1년 치를 받아 화면 폭에 들어가는 최근 주만 보여 준다. 가로 스크롤이 없어 잔디 위에서도 밀어 탭 이동. 칸을 누르면 그날 상태 · 코멘트), 오늘 상태 · 최근 1년 달성률 · 연속, 등록 · 수정 · 삭제 폼 (요일 고르기 또는 요일마다 다른 시각, 알림 기본 제시간).

## 할 일

날짜 없이 적어 두고 다 하면 없애는 목록. 봇 `/td`, 웹 `/todos`, MCP `todo_*`, 말로 ("우유 사야 해", "우유 샀어") 모두 된다.

- 코드는 `common/todo` (`TodoService`), 봇 `bot/todo` (`/td`), 웹 `TodoPageController`, MCP `TodoTools`.
- 완료하면 목록에서 빠지지만 줄은 지우지 않고 `todos.done_at` 만 남긴다. 버튼을 잘못 눌렀을 때 되돌리려고 남기는 것이라 완료한 목록을 보는 화면은 없다.
- 완료한 자리에 바로 되돌리기가 있다: 봇은 바뀐 목록 메시지의 `↩️ 되돌리기` 버튼, 웹은 알림 줄의 되돌리기. 나중에는 `/td undo`. 예전 목록 메시지의 버튼을 또 눌러도 그대로다.
- 고치기: 봇은 `/td edit <할 일> <새 내용>` (띄어쓴 이름은 따옴표로 묶는다) 이나 목록의 `✏️ 고치기` → 할 일 고르기 → 새 내용 답장 (`TodoEditReply`), 웹은 글을 눌러 그 자리에서, MCP 는 `todo_edit`. 완료한 것은 되돌린 뒤에 고친다.
- 봇 목록은 앞에서 30개까지 보여 준다 (텔레그램 글자 수 한도). 할 일은 100자까지, 남은 것과 똑같은 글은 다시 넣지 않는다.

## 가계부: 결제 알림 수신

계획 전체는 [docs/ledger-plan.md](docs/ledger-plan.md). 지금은 알림 원문을 받아 결제로 만드는 단계까지 있다.

```
POST /hook/notifications                 (web, 리버스 프록시로 공개된 주소)
Authorization: Bearer <TOY_HOOK_API_KEY>
X-Source-App: <알림을 보낸 앱>            (선택)
Content-Type: text/plain

<알림 내용 그대로>
```

- 응답은 `{"status": "saved" | "duplicate" | "empty"}` 뿐이고 저장한 데이터는 돌려주지 않는다. 키가 틀리면 401, 4000자를 넘으면 413, IP 하나가 1분에 30번을 넘기면 429.
- charset 이 없어도 UTF-8 로 읽는다. 같은 앱의 같은 알림이 10분 안에 다시 오면 한 번만 저장한다 (`ledger_raw_messages.body_hash`, `received_slot`). 그보다 늦게 온 같은 글자는 새 원문이다.
- 받으면 원문을 저장한 뒤 바로 `NotificationParser` 로 읽어 가맹점(`ledger_merchants`)과 결제(`ledger_transactions`)를 만든다.
  - 카드사별 형식에 맞추지 않고 승인/취소 · 금액(원 · 쉼표 · 외화) · 날짜와 시각 · 카드 · 할부를 찾아 지운 뒤, 남은 마지막 덩어리를 가맹점으로 본다.
  - 결과는 원문의 `parse_status` 로 남는다: `PARSED` 결제로 만듦 · `IGNORED` 결제 아님(광고 · 청구 안내 · 거절) · `FAILED` 못 읽음 (사유는 `parse_error`).
  - 취소는 60일 안의 같은 가맹점 · 금액 원거래에 취소 시각을 찍는다. 못 찾으면 음수 금액으로 넣는다.
  - 파서를 고친 뒤 `POST /api/ledger/reprocess` (MCP `reprocess_ledger`) 로 `PARSED` 가 아닌 원문을 다시 처리한다.
  - 폰이 보내지 못한 알림(캡처 등)은 MCP `ledger_add_raw_message` · `/lg rawadd [-at "12-03 06:00"] [-app 앱] <알림 내용>` 으로 받은 시각 · 앱과 함께 옮겨 넣는다. 처리는 폰 알림과 같다 (입출금처럼 결제가 아니면 `IGNORED` 로 원문만 남는다).
  - 은행 출금 알림("출금 / 금액원 받는쪽 계좌(끝자리) / 시각")은 받는 쪽을 가맹점, 출금 계좌를 결제수단으로 읽는다. 받는 쪽을 출금 기록 상대로 정했을 때만(`ledger_merchants.record_withdrawals`, MCP `ledger_record_withdrawals` · `/lg wd add`) 정한 이름 · 분류로 묻지 않고 결제가 된다. 나머지 출금(이체 등)은 `IGNORED` 로 원문만 남는다.
- 같은 결제를 두 경로(문자 · 카드사 앱)로 받으면 보낸 앱이 달라서 두 건이 된다. 한 카드에는 한 경로만 받는다.

### 질문 (4단계)

- 결제가 생기면 질문(`ledger_questions`)을 만들고, bot 이 5초마다 보낼 차례가 된 질문을 보낸다. 질문은 버튼과 메시지 id 가 필요해서 알림 큐를 거치지 않는다.
  - 음수(원거래 없는 취소) 결제와 "안 묻기" 가맹점(`ask_policy = NEVER`)은 묻지 않는다. 결제가 취소되면 질문은 `CANCELED`.
  - 보내기가 잠깐 실패하면 1분 뒤 다시, 봇이 막혔으면 `SKIPPED`.
- 답: 질문 메시지에 답장하면 그 질문, 답장 없이 그냥 보낸 글은 가장 최근에 물어본 질문. 질문이 아닌 메시지에 답장한 글 · 사진은 답으로 기록하지 않는다 (금액이 있으면 직접 기록, 아니면 안내만).
  - 답하면 질문 메시지가 `✅ 가맹점 금액 → 답` 으로 바뀌고 버튼이 사라진다.
  - 버튼: 같은 가맹점에 했던 최근 답 3개 · 건너뛰기 · 이 가게는 안 묻기.
- 답 원문(`answer_text`)을 저장하고, 품목으로 바꾸는 건 아래 답 해석이 한다.

### 일반 글 처리 (명령어가 아닌 글)

`/` 명령어와 버튼은 그대로 명령으로 처리한다. 일반 글은 ① 상주 Claude Code 세션 → (못 쓰면) ② API 라우터 → (못 쓰면) ③ 규칙 순서로 처리한다.

**① 상주 Claude Code 세션** (`claude-agent` 컨테이너, `ops/claude-agent`)
- 채팅마다 `claude -p --input-format stream-json` 프로세스 하나를 띄워 두고 글을 넘긴다. 대화를 기억해서 "방금 것" 을 안다. 20턴 · 12시간 · 컨텍스트 60k 토큰을 넘으면 다음 글에서, 턴이 실패하면 새 세션.
- 도구 목록은 세션을 띄울 때 받는다. api 를 배포하면 워크플로가 `claude-agent` 를 재시작해 새 도구가 바로 보인다 (대화 기억은 초기화). 새 도구는 `AUTO_TOOLS` 에 넣기 전까지 🔐 확인을 거친다.
- 도구는 toy MCP(api)만 (`--tools ToolSearch`, `--strict-mcp-config`). 가계부 · 크롤 · 로그를 쓴다. 주문내역 브라우저 · `reprocess_ledger` 같은 운영 도구는 뺀다 (`HIDDEN_TOOLS`).
- 도구 설명은 처음에 넘기지 않고 쓸 때 ToolSearch 로 불러온다 (`ENABLE_TOOL_SEARCH`). 새 세션의 기본 입력이 약 11.7k → 3.7k 토큰으로 준다. 처음 쓰는 도구는 모델 호출이 한 번 늘어난다.
- 조회와 되돌릴 수 있는 가계부 기록(답 달기 · 직접 기록 · 품목 고치기 등)은 바로 한다. 그 밖의 도구(지우기 · 취소 · 크롤 등록 · 끄기 등)는 권한 게이트(`gate.mjs`, `--permission-prompt-tool`)를 거쳐 bot 이 "🔐 이렇게 할까옹?" ▶ 실행 / ✋ 그만 버튼으로 묻는다 (`/lg agentok · agentno`, 10분 지나면 하지 않음).
- 봇 기능(가계부 · 크롤 · 봇 동작)과 상관없는 글(인사 · 잡담 · 일반 질문 · 글쓰기 등)은 도구 없이 대화하듯 답한다. 웹 검색은 못 하니 최신 정보는 모른다고 답한다.
- 봇 기능인데 할 수 없으면 요청 · 살펴본 것 · 판단 · 결과 · 해 볼 것을 정리해 답한다 (`system-prompt.md`). API 라우터(②)는 지금처럼 가계부만 다룬다.
- 인증은 구독 장기 토큰 `TOY_CLAUDE_CODE_OAUTH_TOKEN` (`claude setup-token`). 비어 있으면 꺼진 채 뜬다. 모델 기본 haiku (`TOY_CLAUDE_AGENT_MODEL`).
- 로그: `logs` 볼륨의 `toy-claude-agent.log` (턴마다 도구 · 시간 · 토큰(새 입력 · 캐시 쓰기 · 캐시 읽기 · 컨텍스트), 글 원문은 bot 로그에).

**② API 라우터** (세션을 쓸 수 없을 때 — 토큰 없음 · 연결 실패 · 오류)
- Claude 가 처리 방법을 고른다 (`ClaudeMessageRouter`, 구조화된 출력, `api_call_logs` 의 `ledger.route`):
  질문의 답(`ANSWER`) · 품목 고치기(`REVISE`) · 지우기(`DELETE`) · 지울 결제 찾기(`FIND_DELETE`) · 직접 기록(`MANUAL`) · 합계 보기(`SUMMARY`) · 알 수 없음(`UNCLEAR`).
  - 판단에 넘기는 것: 답장한 봇 메시지, 답을 기다리는 질문, 최근 30일 결제 15개, 최근 대화 20개(`ledger_chat_messages`, 14일 보관). 그래서 "방금 것", "아까 그거" 를 알 수 있다.
  - 실행은 봇 코드가 한다. Claude 가 고른 결제 · 질문 id 는 넘긴 목록에 있는 것만 쓴다. 지우기는 확인 버튼을 한 번 더 거친다.
  - 처리하지 못하면 요청 · 살펴본 것 · 판단(이유) · 결과 · 해 볼 것을 정리해 답하고, WARN 로그(`routeAction` · `routeReason` · `routeFailure`)로 남긴다.
  - 키가 없거나 Claude 호출이 실패하면 규칙으로 처리한다 (지워 달라는 말 → 답장한 메시지에 달린 결제 · 가게 이름으로 고르기, 품목이 있는 결제 메시지에 답장 → 고치기, 기다리는 질문 → 답, 그 밖 → 직접 기록).
- 대화 기록: 받은 글 · 버튼 · 사진 설명과 봇이 보내거나 고친 메시지. 관련 결제는 처리 중인 결제(MDC) · 버튼(`/lg del 7` 등)에서 붙인다.

### 답 해석 (5단계)

- bot 이 10초마다 해석 안 한 답을 Claude(`ClaudeAnswerInterpreter`, 구조화된 출력)로 품목(`ledger_items`: 이름 · 수량 · 금액 · 분류 · 메모)으로 바꾼다.
  - 분류는 `ledger_categories` (대분류 > 소분류) 안에서 고른다. 목록은 매 요청 메시지에 넣으므로 `/lg cat add · del` 로 바꾸면 다음 해석부터 반영된다.
    - 기본 (대분류 15개, V13 마이그레이션으로 DB 에 들어가 있다. 새 채팅은 분류가 빈 채로 시작한다): 식비 · 주거/통신 · 보험 · 생활용품 · 패션/미용 · 건강 · 교육 · 육아 · 교통/차량 · 문화생활 · 여행 · 경조사/모임 · 용돈 · 구독 · 기타. 전체 목록은 `V13__ledger_categories_v2.sql`.
    - 봇의 분류 바꾸기 버튼은 대분류 → 소분류 두 단계로 고른다.
  - 가게별 분류 기억 (V17): 답 해석 · 분류 바꾸기로 정한 분류를 가게(`ledger_merchants`)에 기억하고, 그 가게의 다음 결제는 알림이 오자마자 그 분류로 넣는다. 답하면 답 기준으로 다시 정한다.
  - 가게 이름 추정 (`LedgerCategoryGuessJob`, 1분마다): 아무도 분류하지 않은 결제(건너뜀 · 안 묻는 가게)는 가게 이름만으로 Claude 가 분류를 추정한다 ("풍덕천주유소" → 교통/차량 > 주유). 가게마다 한 번만 부르고, 이름으로 알 수 없으면 분류 없이 둔다.
    - 소분류가 있는 대분류는 소분류 중에서, 없는 대분류는 대분류로 고른다. 데이트 · 회식 같은 목적 분류는 답에 단서가 있을 때만.
    - LLM 이 목록에 없는 이름을 내면 소분류 → 대분류 → 기타 순서로 맞춘다.
    - 분류를 지우면 그 분류의 품목 · 결제는 소분류면 같은 대분류의 기타(없으면 대분류만)로, 대분류면 기타로 옮긴다. 기타는 지울 수 없다.
  - 결제의 대표 분류(`ledger_transactions.category_major · category_minor`)는 금액이 가장 큰 품목의 분류 (금액을 모르면 첫 품목). `/lg list` 의 분류별 소계는 이 대표 분류 기준이다.
  - Claude 요청 · 응답은 호출마다 `api_call_logs` 에 남긴다 (용도 `ledger.answer · manual · image · manual-image · revise`, 모델, 성공 · 실패, HTTP 상태, 토큰, 걸린 시간). 본문만 저장하고 API 키 같은 헤더는 남기지 않는다. 사진 base64 는 길이만 남긴다. 기록이 실패해도 해석은 그대로 진행한다.
  - 끝나면 질문 메시지를 `✅ 쿠팡이츠 21,000원 / → 치킨 18,000원 (식비) / → 콜라 ×2 (카페/간식) · 동료 것` 으로 바꾼다.
  - 품목 메시지 아래 `🏷 분류 바꾸기` 버튼: 분류 목록에서 고르면 그 결제의 품목 · 대표 분류를 모두 바꾼다 (`/lg recat · setcat <결제 id>`). 수동 입력 결과에도 붙는다.
  - 결제가 아닌 알림이 결제로 들어오면 아예 지운다: `🗑 삭제` 버튼 (질문 · 품목 · 건너뛴 메시지), 그 메시지에 "삭제해줘" · "필요 없어" 로 답장, 또는 답장 없이 "정산서 지워줘" 처럼 보내면 가게 이름이 맞는 최근 결제(없으면 최근 5개)를 버튼으로 보여 준다. 한 번 더 묻고(`/lg del · delok <결제 id>`) 결제 · 품목 · 질문 · 주문 연결을 지운다.
    - 알림 원문은 `DISMISSED` 로 남아 다시 처리(reprocess)해도 결제가 되지 않는다. `↩️ 되돌리기` (`/lg undel <원문 id>`) 는 원문을 다시 처리해 결제를 새로 만든다 (질문도 다시). 직접 적은 결제는 원문이 없어 되돌릴 수 없다.
    - 카드사 취소 문자로 들어온 취소는 지우지 않고 목록에 "취소" 로 남는다. MCP: `ledger_delete_transaction` · `ledger_restore_deleted` (지우기), `ledger_cancel_transaction` (취소 표시).
  - 메신저 앱(Slack · 텔레그램 · 디스코드 등) 알림은 결제로 읽지 않는다 (IGNORED). 카카오톡은 카드사 알림톡이 와서 막지 않는다.
  - 말로 고치기: 품목이 있는 결제 메시지(질문 메시지 · 주문내역 알림)에 답장하면 ("마른오징어는 간식이야", "콜라는 빼줘", "치킨 18000원") Claude 가 지금 품목을 그 말대로 고친 전체 목록을 내고, 메시지를 바꾼다.
  - 주문내역으로 묻지 않고 채운 결제는 "📦 주문내역에서 채웠다옹" 메시지로 알린다 (분류 바꾸기 버튼 · 답장으로 고치기).
  - 요청 한도 · 서버 · 연결 오류는 다음 주기에 다시, 3번 실패하거나 다시 해도 같은 오류(400 등 · 거절)면 포기한다. 답 원문은 남는다.
  - 키 · 권한 · 크레딧 오류(401 · 403 · 크레딧 부족 400)는 답 탓이 아니라서 시도 횟수를 쓰지 않는다. 10분 쉬고 다시 해 보며, 텔레그램으로 한 번 알린다. 고치면 쌓인 답을 이어서 정리한다.
- 답을 기다리는 질문이 없을 때 보낸 글은 수동 입력으로 본다 ("점심 김치찌개 9000원"). Claude 가 지출로 읽으면 수동 결제(`source = MANUAL`)와 품목을 만들고, 아니면 안내만 한다.
- 사진 답 (영수증 · 주문 화면): 글 답과 같은 기준으로 질문을 고르고, 받자마자 사진을 Claude 로 읽어 답(`캡션 · 📷 치킨, 콜라`)과 품목을 함께 저장한다. 사진 글(캡션)은 누구 것인지 같은 단서로 쓴다.
  - 질문이 없으면 영수증으로 읽어 수동 결제를 만든다. 읽지 못하면 질문은 그대로 두고 글로 답해 달라고 한다.
  - 사진은 저장하지 않는다 (텔레그램에서 받아 요청에만 쓴다). 긴 변 1600px 이하 중 가장 큰 크기를 받는다.
- `TOY_ANTHROPIC_API_KEY` (bot 만) 가 비어 있으면 해석하지 않는다. 답은 쌓이고, 키를 넣고 bot 을 다시 띄우면 쌓인 답부터 처리한다.
  - 모델 · effort 는 `TOY_LEDGER_LLM_MODEL` (기본 `claude-opus-5-5`) · `TOY_LEDGER_LLM_EFFORT` (기본 `low`).
- 사진 답(영수증 · 주문 화면)은 아직 없다.

### 외화 원화 환산

- 외화 결제(`USD 12.99`, `5.50 달러`)는 받을 때 바로(결제를 저장한 뒤, DB 트랜잭션 밖에서) 결제일 기준 환율로 원화 금액(`ledger_transactions.amount_krw`)을 채운다. 원화 결제는 처음부터 금액 그대로.
  - 환율: Frankfurter (`api.frankfurter.dev`, 유럽중앙은행 기준 환율, 키 없음). 통화와 날짜만 보낸다. 주말 · 휴일 결제는 직전 영업일 환율.
  - 같은 날짜 환율은 `ledger_fx_rates` 에 저장해 다시 묻지 않는다.
  - API 가 실패해도 결제는 저장되고 원화 금액만 비어 있다. bot 이 1시간마다 비어 있는 것만 다시 환산한다 (`LedgerFxJob`).
  - 그래서 web 도 외부(환율 API)로 요청을 보낸다 (LLM 은 여전히 bot 에서만).
  - 카드 해외 수수료는 `TOY_LEDGER_FX_FEE_RATE` (0.015 = 1.5%, 기본 0) 만큼 환율에 더한다. 실제 청구액과는 수수료 · 매입일 환율만큼 차이가 난다.
- `/lg list` 합계 · 분류별 소계는 원화 금액으로 낸다 (`합계 28,342원 (외화 환산 포함)`, `ANTHROPIC 5.5 USD (≈7,342원)`). 환산 전이면 `+ 5.5 USD (환산 전)` 으로 따로 적는다.
- `TOY_HOOK_API_KEY` 는 `TOY_INTERNAL_API_KEY` 와 다른 값으로 둔다 (폰에 두는 키라서). 비어 있으면 모든 요청을 거부한다.
- 로그인 체인과 따로 돈다: 세션 · CSRF 없음, 키만 본다.

### 주문내역 수집 준비 (7단계)

- `order-browser` 컨테이너: 크롤용 `browser` 와 따로 띄운 Chrome. 로그인 쿠키가 남는 프로필(`$APP_HOME/order-browser-profile`, 컨테이너 사용자만 읽는 700)을 쓰고, 세션은 한 번에 하나.
- 로그인은 사람이 직접 한다. 비밀번호는 어디에도 저장하지 않는다.
  1. MCP `order_browser_login` 으로 로그인 창을 연다 (기본: 네이버 로그인, 10분).
  2. 집 안에서 `http://<NAS 내부망 IP>:7900` (noVNC) 에 `TOY_ORDER_BROWSER_VNC_PASSWORD` 로 들어가 로그인한다. **로그인 상태 유지** 를 켠다.
  3. `order_browser_close` 로 닫고, `order_browser_open` 으로 주문내역 페이지를 열어 로그인 · 차단 여부를 본다.
- 7900 은 `TOY_INTERNAL_BIND_IP` 에만 열린다. 공유기 포트포워딩 · 리버스 프록시에 연결하지 않는다 (로그인된 쇼핑 계정 브라우저를 조작할 수 있다).

### 주문내역으로 품목 채우기 (7단계, 네이버페이)

- 알림으로 들어온 원화 승인은 결제 시각 1분 · 5분 · 30분 뒤에 주문내역을 찾아본다 (`ledger_transactions.order_lookup_at`). 질문은 결제 3분 뒤에 보낸다 (`TOY_LEDGER_QUESTION_DELAY`).
- crawler `LedgerOrderJob` 이 찾아볼 결제가 있을 때만 주문내역 브라우저로 네이버페이 결제내역 첫 페이지를 읽고, **금액이 같고 시각 차이가 3분 안** 인 것 중 가장 가까운 결제와 맞춘다. 주인 채팅(`TOY_OWNER_CHAT_ID`)의 결제만.
  - 네이버 주문(스마트스토어 · 컬리 등)은 주문 상세에서 품목마다 이름 · 수량 · 금액, 외부 쇼핑몰 간편결제는 대표 이름("… 외 1개")과 금액.
  - 맞추면 `ledger_orders` 에 저장하고 품목 요약(`📦 네이버페이 컬리N마트: 갓구운 만전김 16개입 5,390원, …`)을 질문의 답으로 단다. 품목 · 분류는 글 답과 같이 bot 이 Claude 로 만든다. 질문을 보내기 전이면 묻지 않고, 보낸 뒤면 질문 메시지가 품목으로 바뀐다.
  - 세 번 다 못 찾으면 그만 (질문으로 넘어간다). 포인트를 섞어 써서 카드 금액이 다르면 못 맞춘다.
- 네이버 로그인이 풀리면 텔레그램으로 알리고(12시간에 한 번), 30분씩 쉬며 다시 해 본다. 위 "주문내역 수집 준비" 대로 다시 로그인하면 이어서 찾는다.
- 배송지 · 연락처 같은 개인정보는 받지도 저장하지도 않는다 (브라우저 안에서 필요한 필드만 골라 받는다).

## 로그

- 운영(dev · prod 프로필): 콘솔(`docker logs`)은 사람이 읽는 형식, 파일은 ECS JSON (`/app/logs/<앱>.log`, compose 의 `logs` 볼륨, 하루 단위로 나눠 7일 보관). 로컬 · 테스트는 콘솔만.
- 레벨: `com.nokchax.toy` 는 INFO, 라이브러리는 WARN.
- 진입점에서 MDC 필드를 붙여 앱이 달라도 한 결제의 로그를 이어 본다 (`common/logging/LogContext.kt` 의 `LogFields`).
  - 스케줄 작업: `job`, `runId` · 결제 · 질문 · 원문 · 크롤 · 알림: `transactionId`, `questionId`, `rawMessageId`, `crawlId`, `notificationId`
  - 텔레그램: `chatId`, `updateId`, `command` · 웹 요청(api · web): `requestId` · MCP 도구: `tool` · Claude 호출: `apiCallLogId`
- 로그 필드: 메시지는 사람이 읽을 짧은 글, 값은 모두 JSON 필드로 넣는다 (메시지에 보이는 값도 필드에 따로 있다). 필드 이름은 MDC 와 같이 camelCase 한 단계 (`requestUri`, `telegramText` …). 콘솔에는 메시지만 보인다.
- 웹 요청(api · web, `RequestLogFilter`): 끝날 때 한 줄, 메시지는 콘솔에서 읽을 요약 (`POST /mcp → 200 (12ms)`). 같은 값은 아래 필드에도 있다.
  - 필드: `requestMethod` · `requestUri` · `requestParam`(쿼리) · `requestIp` · `requestHeader` · `requestBody` · `responseStatus` · `responseHeader` · `responseBody` · `elapsedTime`(ms)
  - 헤더는 JSON 글 하나로 (`{"content-type":"application/json", …}`), 헤더마다 OpenSearch 필드가 생기지 않게. 키 · 쿠키 헤더와 로그인 쿼리 값은 `***`.
  - `/mcp` 는 응답이 SSE 라 요청 본문(JSON-RPC)만, 도구가 돌려준 값은 `McpToolLogAspect` 가 `mcpResult` 로 남긴다 (메시지 "MCP 도구 성공 · 거절 · 실패", 도구 이름은 MDC `tool`, `elapsedTime`, 거절 이유 `mcpError`).
  - 본문은 각각 10KB(한글 약 3,400자)까지. HTML · 사진은 종류와 크기만.
- 텔레그램(bot): 받은 글 · 버튼 데이터 · 사진 설명과 보낸 · 고친 메시지(글 · 버튼)를 그대로 남긴다 (`telegramType` · `telegramText` · `telegramMessageId` · `telegramReplyTo` · `telegramButtons`).
- 모으기 · 보기 (`compose.yaml` 아래쪽 · `ops/logs`): Fluent Bit 가 `logs` 볼륨을 읽어 OpenSearch 의 `toy-logs` 데이터 스트림에 넣고(14일 보관), OpenSearch Dashboards 로 본다.
  - Elasticsearch 가 아닌 이유: 8.15+ 는 seccomp 를 반드시 쓰는데 Synology DSM 커널에 seccomp 가 없다. OpenSearch 는 끌 수 있다 (`bootstrap.system_call_filter: false`).
  - 화면: `http://<TOY_INTERNAL_BIND_IP>:5601`, 로그인 `toy` / `TOY_LOGS_PASSWORD` (Caddy basic auth, `logs-web`). Discover 에서 `transactionId:6`, `service.name:toy-bot` 처럼 거른다.
  - OpenSearch / Dashboards 는 보안 플러그인을 끄고 도커 네트워크 · NAS 의 127.0.0.1:9200 에만 둔다. 공유기 포트포워딩 · 리버스 프록시에 연결하지 않는다.
  - 배포 워크플로가 앱을 올린 뒤 매번 로그 스택도 올린다 (바뀐 게 없으면 그대로). `logs-setup` · `dashboards-setup` 은 보관 정책 · 템플릿 · 인덱스 패턴을 만드는 일회용 컨테이너.
- 가리는 것: `Authorization` · `X-Api-Key` · `Cookie` · `Set-Cookie` 헤더, 쿼리의 `code` · `state` · `token` · `key` 등 값 (`***`). Claude 요청 · 응답 본문은 로그 대신 `api_call_logs` 에.

## 로컬 실행

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home
./gradlew test

cp .env.example .env && chmod 600 .env   # 프로젝트 루트. 필요한 값을 채운다
./gradlew :bot:bootRun                   # local 프로필: ./data 에 H2 파일 DB
./gradlew :crawler:bootRun               # 다른 터미널에서. 네 앱이 같은 H2 파일을 함께 연다
./gradlew :api:bootRun              # http://localhost:8090
./gradlew :web:bootRun              # http://localhost:8080
```

- 앱이 프로젝트 루트의 `.env` 를 직접 읽는다 (`spring.config.import: optional:file:.env[.properties]`). 같은 이름의 환경변수가 있으면 환경변수가 우선한다.
- 브라우저로 가져오기를 로컬에서 쓰려면 `docker compose up -d browser` 후 `.env` 에 `TOY_CRAWL_BROWSER_URL=http://localhost:4444`.
- 토큰 없이 띄우면 bot 은 텔레그램 연결 없이 뜬다 (알림은 큐에 남는다).
- 운영과 떨어진 인스턴스로 동작을 확인할 때(에이전트 검증)는 `.claude/skills/verify-toy/` 를 쓴다. 루트 `.env` · `./data` 를 읽지 않는 빈 폴더에서 가짜 키로 띄운다.
  - 이때 켜는 `verify` 프로필은 web 화면을 로그인 없이 owner 로 열고(루프백 요청만), bot 에 가짜 텔레그램 업데이트 입구(127.0.0.1)를 연다. `dev` · `prod` 프로필, H2 가 아닌 DB, `server.address` 가 127.0.0.1 이 아니면 앱이 시작하지 않는다 (`VerifyProfile`). 운영 `.env` 에 넣지 않는다.
- `TOY_TELEGRAM_ALLOWED_CHAT_IDS` 를 비워두고 봇에 `/help` 를 보내면 내 chat id 를 알려준다.
- 같은 봇 토큰으로 로컬과 NAS 에서 동시에 띄우지 않는다 (텔레그램은 토큰당 연결 하나만 허용). 로컬 개발은 테스트용 봇 토큰으로.

## 다음 단계

- 브라우저 Fetcher 로 로그인이 필요한 페이지 (지금은 JS 렌더링만)
- web 페이지에서 크롤 수정 (지금은 읽기 전용)
- 사이트별 요청 간격 제한, 오래된 `crawl_items` · `crawl_histories` 정리
