# 결제 알림 수신 (핵심 흐름)

폰(MacroDroid)이 카드 · 은행 앱 알림 본문을 web `/hook/notifications` 로 보내면, toy 는 원문을 `ledger_raw_messages` 에 저장하고 알림 템플릿으로 읽어 가맹점(`ledger_merchants`)과 결제(`ledger_transactions`)를 만들고, 결제마다 질문(`ledger_questions`, `WAITING`)을 만든다. 같은 앱의 같은 알림은 10분 안에 다시 오면 한 번만 저장하고, 키가 틀리면 거부하며, 맞는 템플릿이 없는 새 형식은 원문을 `PENDING` 으로 두고 템플릿 승인을 기다린다.

## Sub-features

- `ingest-parse` 기본 템플릿과 맞는 원화 승인 알림 → 원문 `PARSED` + 결제 1건 + 질문 `WAITING`.
- `ingest-duplicate` 같은 앱 · 같은 본문을 다시 보내면 `duplicate`, 행이 늘지 않는다.
- `ingest-auth` 키가 틀리면 401, 저장하지 않는다.
- `ingest-new-format` 맞는 템플릿이 없으면 `PENDING` ("맞는 템플릿이 없음 (새 형식, 템플릿 승인 대기)"), 템플릿을 넣고 다시 처리하면 `PARSED` + 결제.
- `ingest-ignored` 결제가 아닌 알림(전자결재 등)은 `IGNORED`, 결제 없음.
- `ingest-fx` 외화(USD) 결제는 받을 때 결제일 환율로 원화 금액(`amount_krw`)을 채운다.

## How to get to it (user POV)

- 폰 MacroDroid 가 `POST /hook/notifications` (`Authorization: Bearer <훅 키>`, `X-Source-App: <앱 패키지>`, `text/plain` 본문).
- 폰이 못 보낸 알림을 옮겨 넣기: bot `/lg rawadd …` 또는 MCP `ledger_add_raw_message` (처리는 같다).
- 결과 보기: api `GET /api/ledger/raw-messages` · `GET /api/ledger/transactions` · `GET /api/ledger/questions`, MCP `ledger_raw_messages` · `ledger_transactions`, web `/ledger` 화면(로그인 필요), bot 질문 메시지(텔레그램 필요).

## Driving it with verify-toy

Preconditions:

- `$V launch web api` 후 `$V doctor` 가 모두 `ok`.
- 빈 DB (`$V sql ledger-ingest before "SELECT (SELECT COUNT(*) FROM ledger_raw_messages) raw_cnt, (SELECT COUNT(*) FROM ledger_transactions) tx_cnt"` 가 `0 | 0`).

- **알림 보내기 (`ingest-parse`).** 신한카드 승인 문자 형식의 가짜 알림을 보낸다. `$V hook ledger-ingest send --app com.verify.sms $'[Web발신]\n신한카드(0000)승인 홍*동 8,800원(일시불)12/08 08:15 verify분식 누적123,456원'`. HTTP 200, 본문 `{"status":"saved"}`.
- **원문 확인.** `$V api ledger-ingest raw GET /api/ledger/raw-messages`. 그 원문이 `"parseStatus":"PARSED"`, `"sender":"com.verify.sms"`.
- **결제 확인.** `$V api ledger-ingest tx GET /api/ledger/transactions`. `"merchant":"verify분식"`, `"amount":8800.00`, `"amountKrw":8800.00`, `"paymentMethod":"신한카드(0000)"`, `"source":"NOTIFICATION"`, `"questionStatus":"WAITING"`, `rawMessageId` 가 위 원문 id.
- **DB 부수 효과.** `$V sql ledger-ingest rows "SELECT r.id raw_id, r.sender, r.parse_status, t.id tx_id, t.amount, t.payment_method, m.raw_name merchant FROM ledger_raw_messages r LEFT JOIN ledger_transactions t ON t.raw_message_id = r.id LEFT JOIN ledger_merchants m ON m.id = t.merchant_id ORDER BY r.id"` 와 `$V sql ledger-ingest questions "SELECT id, transaction_id, status FROM ledger_questions ORDER BY id"`. 원문 1 ↔ 결제 1 ↔ 질문 1 (`WAITING`).
- **중복 (`ingest-duplicate`).** 같은 명령을 한 번 더. `{"status":"duplicate"}`, 위 SQL 행 수가 그대로.
- **잘못된 키 (`ingest-auth`).** `$V hook` 은 맞는 키만 쓰므로 curl 로 직접: `curl -s -o /dev/null -w '%{http_code}\n' -X POST "http://127.0.0.1:$(grep WEB_PORT ~/.cache/verify-toy/$(cat ~/.cache/verify-toy/current)/instance/verify.env | cut -d= -f2)/hook/notifications" -H 'Authorization: Bearer wrong' --data-binary 'verify' | tee -a "$($V evidence)/ledger-ingest/auth.txt"`. `401`, 원문 수가 그대로.
- **새 형식 (`ingest-new-format`).** `$V hook ledger-ingest new-format --app com.verify.card "현대카드 승인 12,500 일시불 12/08 08:10 verify김밥 성수점"` → `saved`, raw 조회에서 `"parseStatus":"PENDING"`, `"parseError":"맞는 템플릿이 없음 (새 형식, 템플릿 승인 대기)"`, 결제 없음. 템플릿을 넣고 다시 처리: `$V mcp ledger-ingest add-template ledger_add_template '{"name":"verify 현대카드 승인","pattern":"현대카드 승인 {amount} {installments} {datetime} {merchant}","isPayment":true,"fieldMappings":"paymentMethod=현대카드","sample":"현대카드 승인 12,500 일시불 12/08 08:10 verify김밥 성수점"}'` → `$V mcp ledger-ingest reprocess reprocess_ledger '{}'` 가 `{"processed":1,"parsed":1,…}`, 그 원문이 `PARSED` 이고 `verify김밥 성수점` 12,500원 결제가 생긴다.
- **결제 아님 (`ingest-ignored`).** `$V hook ledger-ingest ignored --app com.verify.work $'카카오그룹 전자결재시스템\n요청한 결재 문서가 승인완료 되었습니다.'` → `saved`, 원문 `IGNORED`, 결제 수가 그대로.
- **외화 결제 (`ingest-fx`).** 신한카드 해외승인 문자 형식: `$V hook ledger-ingest send-usd --app com.verify.sms $'[Web발신]\n신한(0000)해외승인 홍*동 12.99 USD (미국)12/07 21:30 ANTHROPIC 누적123,456원'` → `saved`. `$V api ledger-ingest tx-usd GET /api/ledger/transactions` 에 `"currency":"USD","amount":12.99,"fxRate":1400.000000,"amountKrw":18186.00` (12.99 × 1400). `$V sql ledger-ingest fx-rates "SELECT currency, rate_date, rate FROM ledger_fx_rates"` 에 `USD | 결제일 | 1400`. `$V fx-log ledger-ingest fx-requests` 에 `GET /v1/<결제일>?base=USD&symbols=KRW` 한 줄 — 환율 요청이 외부가 아니라 가짜 환율 서버로 왔다. web 로그에 `USD → KRW (rate 1400.0, fee 0)`.

## Gotchas

- 빈 DB 에도 기본 템플릿 11개가 있다. 아무 형식이나 보내면 `PENDING` 으로 멈춘다. 핵심 흐름 증명에는 위의 신한 승인 문자처럼 기본 템플릿과 맞는 본문을 쓴다. 현대카드 등 템플릿 없는 형식은 `ingest-new-format` 레시피로만 쓴다.
- 새 형식 초안 승인은 원래 bot 의 예/아니오 버튼(`ledger_answer_template`)이다. 이 레시피는 MCP `ledger_add_template` 로 템플릿을 넣으므로 bot 승인 버튼 경로는 검증하지 않은 것이다.
- `X-Source-App` 이 메신저(`com.Slack`, `org.telegram.messenger`, `com.discord` …)면 기본 필터에 걸린다. 카드 알림에는 쓰지 않는다.
- 중복 판정은 앱 + 본문 해시에 받은 시각 10분 창이다 (10분 이상 떨어진 같은 글자는 새 원문). 같은 본문이라도 `--app` 이 다르면 새 건으로 저장된다 (README 의 "두 경로로 받으면 두 건").
- 외화 환율은 `launch` 가 띄운 가짜 환율 서버(1 USD = 1400원, 모든 통화 같은 값)에서 온다. 실제 환율 값 · Frankfurter 응답 형식 변화 · 주말 직전 영업일 처리는 검증하지 않는다 (가짜 서버는 요청한 날짜를 그대로 돌려준다). 같은 날짜 환율은 `ledger_fx_rates` 에 저장돼 두 번째 결제부터는 요청이 없다.
- 운영 환율 주소는 `TOY_LEDGER_FX_BASE_URL` 기본값(`https://api.frankfurter.dev/v1`) 그대로다. verify 인스턴스만 127.0.0.1 로 바꾼다.
- 질문은 `WAITING` 에서 멈춘다. 질문 발송 · 답 · 답 해석(Claude)은 텔레그램 · Anthropic 키가 없어 로컬에서 검증하지 않는다.
- IP 하나가 1분에 30번을 넘기면 429. 반복 실행 때 주의한다.
