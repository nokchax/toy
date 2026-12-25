# api MCP · REST

api 앱은 API 키로 막힌 REST API(`/api/ledger/*`, `/api/crawls/*`)와 MCP 서버(`POST /mcp`, Streamable HTTP)를 연다. Claude Code 같은 MCP 클라이언트가 가계부를 조회하고, 알림 템플릿을 넣고, 결제를 고치고, 크롤을 다룬다. 키가 없거나 틀리면 `/health` 외 모든 요청을 거부한다.

## Sub-features

- `mcp-auth` 키 없이 `/api/*` · `/mcp` 를 부르면 거부, `/health` 는 열림.
- `mcp-ledger-read` `ledger_raw_messages` · `ledger_transactions` · `ledger_questions` · `ledger_summary` · `ledger_templates` 조회.
- `mcp-ledger-edit` `ledger_edit_payment` 로 결제의 가게 이름 · 결제수단 고치기 (REST `PATCH /api/ledger/transactions/{id}` 와 같은 동작).
- `mcp-templates` `ledger_add_template` → `reprocess_ledger` 로 `PENDING` 원문 처리 ([결제 알림 수신](./ledger-ingest.md) 의 `ingest-new-format`).
- `mcp-todo` `todo_add` · `todo_list` · `todo_edit` · `todo_done` · `todo_undo`.
- `mcp-crawl` `preview_crawl` · `register_crawl` · `list_crawls` ([크롤](./crawl.md)).

## How to get to it (user POV)

- MCP 클라이언트 등록: `claude mcp add --transport http toy http://<host>:8090/mcp --header "Authorization: Bearer <키>"` 후 도구 호출. 검증에서는 등록하지 않고 `$V mcp` 가 같은 요청(initialize → notifications/initialized → tools/call)을 보낸다.
- REST: `Authorization: Bearer <키>` 또는 `X-Api-Key: <키>` 로 `/api/...`.

## Driving it with verify-toy

Preconditions:

- `$V launch web api`, `$V doctor` 가 모두 `ok`.
- 결제가 하나 이상 있다: [결제 알림 수신](./ledger-ingest.md) 의 **알림 보내기** 를 먼저 한다.

- **키 없이 거부 (`mcp-auth`).** `curl -s -o /dev/null -w '%{http_code}\n' "http://127.0.0.1:$(grep API_PORT ~/.cache/verify-toy/$(cat ~/.cache/verify-toy/current)/instance/verify.env | cut -d= -f2)/api/ledger/transactions"` 가 `401`. 같은 주소의 `/health` 는 `200`.
- **템플릿 조회 (`mcp-ledger-read`).** `$V mcp api-mcp templates ledger_templates '{}'`. SSE `data:` 줄의 `"isError":false`, `templates` 에 `신한카드 승인 문자` 등 11개, `filters` 에 `SENDER_EXCLUDE`.
- **결제 조회.** `$V mcp api-mcp transactions ledger_transactions '{}'`. 알림으로 만든 결제(`verify분식` 등)가 보인다. 같은 내용을 `$V api api-mcp tx GET /api/ledger/transactions` 로 한 번 더 본다.
- **결제 고치기 (`mcp-ledger-edit`).** REST 로: `$V api api-mcp edit PATCH /api/ledger/transactions/<id> '{"merchant":"verify분식 본점"}'`. MCP 로 할 때는 `ledger_edit_payment` 의 인자 이름을 `api/src/main/kotlin/com/nokchax/toy/api/mcp/LedgerPaymentTools.kt` 의 `@McpToolParam` 에서 본다. 응답에 바뀐 가게, 이어서 `$V api api-mcp tx-after GET /api/ledger/transactions` 에서 그 결제의 `merchant` 가 `verify분식 본점`.
- **할 일 (`mcp-todo`).** `$V mcp api-mcp todo-add todo_add '{"content":"verify 우유"}'` → `todo_list` 에 나오고, `$V mcp api-mcp todo-edit todo_edit '{"todo":"verify 우유","content":"verify 우유 2개"}'` → `before` 가 `verify 우유`, `todo_list` 에 새 내용. `$V mcp api-mcp todo-done todo_done '{"todo":"verify 우유"}'` 뒤 `todo_list` 에서 빠지며, `$V mcp api-mcp todo-undo todo_undo '{}'` 로 돌아온다.
- **요약.** `$V mcp api-mcp summary ledger_summary '{}'`. 이번 달 합계에 보낸 금액이 들어 있다.

## Gotchas

- 세션에 붙은 `mcp__toy__*` 도구는 **운영** api 앱이다. 검증에 쓰지 않는다. `$V mcp` 만 쓴다.
- `$V mcp` 는 `tools/call` 만 보낸다. 도구 목록 · 인자 이름은 `Ledger*Tools.kt` · `CrawlTools.kt` 등 `api/.../mcp/` 소스의 `@McpTool` · `@McpToolParam` 을 본다.
- 도구 오류는 HTTP 200 + `"isError":true` 로 온다. 응답의 `isError` 를 본다.
- `app_logs` 는 OpenSearch 가 필요해 로컬에서는 설정 없음으로 실패한다. `calendar_*` 는 구글 설정이 비어 있어 거절한다 (정상 동작). `order_browser_*` 는 원격 브라우저가 필요하다. 이 도구들은 로컬에서 검증하지 않는다.
- 도구 설명에 "사람이 부탁했을 때만 부른다" 가 있는 도구(템플릿 · 지우기 등)도 로컬 검증 인스턴스에서는 불러도 된다. 운영에는 부르지 않는다.
