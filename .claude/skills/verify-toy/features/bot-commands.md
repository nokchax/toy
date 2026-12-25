# 텔레그램 봇 명령

bot 앱은 텔레그램 long polling 으로 메시지를 받아 `/lg`(가계부) · `/cr`(크롤) · `/cal`(캘린더) · `/hb`(습관) · `/td`(할 일) 명령과 버튼을 처리하고, 알림 큐와 가계부 질문을 보내며, 질문 답을 Claude 로 품목 · 분류로 바꾼다. 텔레그램으로 보내는 유일한 앱이다. 검증 인스턴스(`verify` 프로필)는 토큰 없이 뜨고, 127.0.0.1 의 가짜 업데이트 입구로 텔레그램 업데이트 JSON 을 받아 같은 처리기에 넣은 뒤 봇이 보냈을 답을 발송하지 않고 돌려준다.

## Sub-features

- `bot-start-offline` 토큰 없이 뜨면 텔레그램에 붙지 않고, 알림 큐 · 질문은 보내지 않은 채 남는다.
- `bot-ledger` `/lg list` 등 가계부 명령.
- `bot-habit` `/hb add` · `/hb list` · `/hb` 와 완료 버튼(콜백).
- `bot-todo` `/td add` · `/td` 와 완료 · 되돌리기 버튼(콜백), `/td edit` 와 고치기 버튼 · 답장.
- `bot-crawl` `/cr add` · `/cr list`.
- `bot-answer` 명령이 아닌 글(가계부 답 · 수동 입력).
- `bot-entry-guard` 운영에는 가짜 업데이트 입구가 없다.

## How to get to it (user POV)

- 운영: 텔레그램 앱에서 봇 대화방에 명령 · 글을 보내거나 버튼을 누른다 (허용한 chat id 만).
- 검증 인스턴스: `$V tg` 가 같은 모양의 업데이트(`message.text`, `callback_query.data`)를 `POST http://127.0.0.1:<bot 입구>/verify/telegram/update` 로 넣는다. chat id 는 `TOY_OWNER_CHAT_ID`(1001), 이 chat 만 허용돼 있다.

## Driving it with verify-toy

Preconditions:

- `$V launch web api bot` (크롤 명령까지 보려면 `crawler` 도), `$V doctor` 가 모두 `ok` (`bot 가짜 업데이트 입구 … 127.0.0.1 에만 연다` 포함).

- **가계부 (`bot-ledger`).** 결제가 있게 [결제 알림 수신](./ledger-ingest.md) 을 먼저 하고 `$V tg bot-commands lg-list "/lg list"`. `replies[0].method` 가 `sendMessage`, `text` 에 `🧾 12월 결제 N건 · 합계 …원` 과 결제 줄 (`ANTHROPIC 12.99 USD (≈18,186원)`).
- **습관 등록 · 목록 (`bot-habit`).** `$V tg bot-commands hb-add "/hb add verify 운동 매일 07:00"` → `✅ 등록했다옹`. `$V tg bot-commands hb-list "/hb list"` → `#1 verify 운동 · 매일 07:00`. `$V tg bot-commands hb-today "/hb"` → 버튼 `{"text":"✅ verify 운동","callback_data":"/hb done 1"}`.
- **버튼 누르기.** `$V tg bot-commands hb-done --callback "/hb done 1" 50` → `method` `editMessageText`, `message_id` 50, `✅ verify 운동 완료다옹 (…)`. 저장 확인: `$V sql bot-commands checks "SELECT habit_id, due_on, status FROM habit_checks"` → `DONE`.
- **할 일 (`bot-todo`).** `$V tg bot-commands td-add "/td add verify 우유"` → `➕ verify 우유 추가했다옹` 과 목록, 버튼 `{"text":"✅ verify 우유","callback_data":"/td done 1"}`. `$V tg bot-commands td-done --callback "/td done 1" 60` → `editMessageText`, `✅ verify 우유 완료다옹` 과 남은 목록, 버튼 `/td undo 1`. `$V tg bot-commands td-undo --callback "/td undo 1" 60` → 목록에 다시 나온다. 고치기: `$V tg bot-commands td-edit "/td edit 1 verify 우유 2개"` → `✏️ 고쳤다옹: verify 우유 → verify 우유 2개`. 버튼으로: `--callback "/td edit" 60` → 할 일마다 `✏️` 버튼, `--callback "/td edit 1" 60` → `force_reply` 가 있는 `sendMessage` 와 그 `message_id`, `$V tg bot-commands td-reply "verify 두유" --reply-to <message_id>` → `→ verify 두유`. 저장 확인: `$V sql bot-commands todos "SELECT id, content, done_at FROM todos"`.
- **크롤 (`bot-crawl`).** `URL=$($V serve fixture.html)` 후 `$V tg bot-commands cr-add "/cr add verify-bot-deals $URL li.deal"` → `✅ 등록 완료다옹 (#<id> verify-bot-deals, 10분마다)` 와 항목 목록. `$V tg bot-commands cr-list "/cr list"` → `🟢 #<id> verify-bot-deals`.
- **발송 없음.** `instance/logs/bot.log` 에 `텔레그램에 연결하지 않음` 이 있고, 텔레그램 API 호출 로그가 없다.
- **운영 보호 (`bot-entry-guard`).** `./gradlew :bot:test --tests '*BotApplicationTest*'` (verify 없으면 `VerifyTelegramEndpoint` 빈이 없다), `--tests '*VerifyTelegramEndpointTest*'` (verify 면 루프백에서 답을 돌려줌, 허용되지 않은 chat 은 빈 답).

## Gotchas

- 이 입구는 텔레그램 수신 · 발송만 대신한다. 실제 텔레그램 연결(long polling), 메시지 발송 · 수정 API 호출, 버튼 콜백 응답(`answerCallbackQuery`)은 검증하지 않는다.
- 답의 `text` 는 봇이 보낼 글 그대로다. 텔레그램의 HTML 해석 · 글자 수 제한은 반영되지 않는다.
- 명령이 아닌 글(`bot-answer`)은 Claude 키가 비어 있어 규칙으로만 처리된다. 답 해석(LLM)은 검증하지 않는다.
- 질문 발송 · 알림 큐 발송은 텔레그램 연결이 있어야 돌아서, verify 인스턴스에서는 `WAITING` · `PENDING` 그대로 남는다.
- `/cal` 은 가짜 구글 캘린더(SKILL.md)의 고정 일정으로 답한다. 가짜 캘린더는 읽기만 해서 일정 추가 · 수정 · 삭제는 실패로 답한다 (정상).
- 운영 봇 토큰(저장소 `.env`, NAS)을 검증 인스턴스에 넣지 않는다. 같은 토큰으로 두 곳에서 띄우면 운영 봇의 연결이 끊긴다.
- 크롤 명령의 대상은 `$V serve` 페이지만 쓴다. 같은 이름(기본 `index.html`)으로 `serve` 를 다시 부르면 그 주소의 내용이 바뀌어, 먼저 등록한 크롤의 다음 실행 결과가 달라진다. 다른 페이지는 `$V serve <파일> <다른 이름>` 으로 띄운다.
