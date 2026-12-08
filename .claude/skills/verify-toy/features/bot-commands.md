# 텔레그램 봇 명령

bot 앱은 텔레그램 long polling 으로 메시지를 받아 `/lg`(가계부) · `/cr`(크롤) · `/cal`(캘린더) · `/hb`(습관) 명령을 처리하고, 알림 큐와 가계부 질문을 보내며, 질문 답을 Claude 로 품목 · 분류로 바꾼다. 텔레그램으로 보내는 유일한 앱이다.

## Sub-features

- `bot-start-offline` 토큰 없이 뜨면 텔레그램에 붙지 않고, 큐 · 질문은 보내지 않은 채 남는다.
- `bot-commands` `/lg list` · `/lg rawadd` · `/cr add` · `/hb done` 등 명령 응답.
- `bot-questions` 결제 질문 발송 · 버튼 · 답 해석.

## How to get to it (user POV)

- 텔레그램 앱에서 봇 대화방에 명령을 보낸다 (허용한 chat id 만).

## Driving it with verify-toy

Preconditions:

- `$V launch external internal bot` (필요하면 crawler 도), `$V doctor` 가 모두 `ok` (`bot 이 텔레그램에 붙지 않음` 포함).

- **오프라인 시작 (`bot-start-offline`).** `$V doctor` 의 bot 항목과 `instance/logs/bot.log` 의 `toy.telegram.token 이 비어 있어서 텔레그램에 연결하지 않음`. [결제 알림 수신](./ledger-ingest.md) 뒤 `$V sql bot-commands questions "SELECT id, status FROM ledger_questions"` 가 `WAITING` 그대로, [크롤](./crawl.md) 뒤 `notification_messages` 가 `PENDING` 그대로.
- **명령 (`bot-commands`) · 질문 (`bot-questions`).** 로컬에서 에이전트가 몰 수 없다. 보고에 "텔레그램 필요, 로컬 검증 불가" 로 적고 시도한 것을 남긴다.

## Gotchas

- 명령은 텔레그램 사용자가 보낸 메시지로만 들어온다. 봇 토큰으로는 봇에게 사용자 메시지를 보낼 수 없어서, 테스트용 봇 토큰이 있어도 사람이 텔레그램 앱에서 보내야 한다.
- 운영 봇 토큰(저장소 `.env`, NAS)을 검증 인스턴스에 넣지 않는다. 같은 토큰으로 두 곳에서 띄우면 운영 봇의 연결이 끊긴다.
- 명령과 짝인 MCP 도구(`/lg` ↔ `ledger_*`, `/cr` ↔ `*_crawl*`)는 같은 서비스를 쓴다. MCP 로 확인한 것은 [internal MCP](./internal-mcp.md) 검증이지 봇 명령 검증이 아니다.
- Claude 답 해석은 `TOY_ANTHROPIC_API_KEY` 가 비어 있어 꺼져 있다. 답은 원문으로만 남는다.
