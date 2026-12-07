---
name: verify-toy
description: toy (텔레그램 크롤 봇 · 가계부) 를 운영과 떨어진 로컬 인스턴스로 띄워 사용자 경로로 몰고 증거를 남긴다. 결제 알림 웹훅(external /hook/notifications) → 원문 · 결제 · 질문, internal REST · MCP, 크롤러 실행 → 알림 큐, external 웹 로그인 벽을 확인할 때 쓴다. "실제 앱에서 되는지 보여 줘", 변경 후 동작 증명, PR 전 수동 확인에 쓴다. 운영 서버 · 운영 DB · 실제 텔레그램 봇에는 절대 붙지 않는다.
---

# verify-toy

toy 의 네 앱(`external` · `internal` · `bot` · `crawler`)을 **빈 실행 폴더**에서 `java -jar` 로 띄우고, 사용자가 쓰는 경로(웹훅 · REST · MCP)로 몰아 결과와 DB 부수 효과를 증거로 남긴다. 모든 단계는 `scripts/verify-toy` 하나로 한다. 저장소 루트에서 실행한다.

```sh
V=.claude/skills/verify-toy/scripts/verify-toy
$V help
```

## 격리 규칙 (먼저 읽는다)

- **`./gradlew :<앱>:bootRun` 을 쓰지 않는다.** bootRun 은 저장소 루트에서 돌아서 루트의 진짜 `.env`(운영 키 · 토큰)와 `./data` H2 를 읽는다. 이 스킬은 bootJar 를 실행 폴더로 복사해 그 폴더에서 띄운다.
- 앱은 `env -i` 로 띄운다. 셸의 `DB_URL` · `TOY_*` 는 넘어가지 않는다. 넣는 값은 `local` 프로필, 실행마다 새로 만든 가짜 키(`verify-hook-…`, `verify-internal-…`), 가짜 네이버 client id 뿐이다. 텔레그램 · Anthropic · 구글 캘린더 · OpenSearch 값은 비운다.
- DB 는 실행 폴더의 H2 파일(`instance/data/toy.mv.db`) 하나다. MySQL · NAS · 운영 MCP(`mcp__toy__*` 도구)는 쓰지 않는다. **세션에 붙어 있는 `toy` MCP 서버는 운영이다. 검증에 쓰지 않는다.** MCP 검증은 `$V mcp` 로 로컬 internal 에만 한다.
- 크롤 대상은 `$V serve` 로 띄운 127.0.0.1 정적 페이지만 쓴다. 외부 사이트를 긁지 않는다.
- 외부로 나가는 요청이 생기는 경로: 외화 결제(`USD 12.99` 등)는 external 이 Frankfurter 환율 API 를 부른다. 원화 알림만 쓰면 나가지 않는다. bot 의 `LedgerFxJob` 도 외화 결제가 있을 때만 부른다.
- 실행이 여러 개 동시에 돌아도 된다. 포트는 빈 포트를 고르고 실행 폴더가 따로다. 단, `$V` 는 `~/.cache/verify-toy/current` 가 가리키는 마지막 실행을 조작한다. 다른 실행을 다루려면 `VERIFY_TOY_RUN=<id>` 를 준다. 이 스킬이 띄우지 않은 인스턴스(사람이 띄운 bootRun, NAS)는 몰지 않는다.

## Launch

```sh
$V build                       # 네 앱 bootJar. 일부만: $V build external internal
$V launch                      # 기본: external internal. 네 앱 모두: $V launch external internal bot crawler
```

- JDK 25 가 필요하다. 셸의 `JAVA_HOME` 이 25 가 아니면 `/opt/homebrew/opt/openjdk@25` 를 쓴다 (`VERIFY_TOY_JAVA_HOME` 으로 지정 가능).
- 실행 폴더: `~/.cache/verify-toy/<run-id>/` (`VERIFY_TOY_HOME` 으로 바꿈). 그 안에 `instance/`(jar · H2 · 로그 · 가짜 키 `verify.env`)와 `evidence/`.
- 준비 = 각 앱 로그에 `Started <App>ApplicationKt` 가 찍히고(Flyway 마이그레이션 · 기본 템플릿 시드가 끝난 뒤) external · internal 은 `/health` 가 200. 빈 DB 에서 시작하고 시드 데이터(알림 템플릿 11개, 메신저 제외 필터)는 마이그레이션이 넣는다. 첫 시작은 앱마다 10초 안팎.
- `launch` 는 준비되지 않으면 그 앱 로그 끝 40줄을 보여 주고 멈춘다. 그 뒤에도 `$V cleanup` 을 한다.

## Doctor

```sh
$V doctor
```

읽기 전용. 하나라도 `FAIL` 이면 몰지 않고 원인부터 본다. 보는 것:
- 실행 폴더에 `.env` 가 없다 (저장소 `.env` 를 읽지 않음)
- 앱마다 pid 가 살아 있고 **이 실행 폴더의 jar** 를 돌린다, `local` 프로필, Flyway 가 연 DB 가 `jdbc:h2:file:./data/toy` (MySQL 이면 FAIL)
- external · internal 은 그 포트를 그 pid 가 열고 `/health` 200
- bot 은 `텔레그램에 연결하지 않음` 로그 (토큰이 비어 있음)
- 빌드 커밋과 지금 HEAD. `(작업 트리에 안 올린 변경 있음)` 이면 jar 가 커밋 안 된 코드를 포함할 수 있다. 고친 뒤에는 `$V build` 를 다시 한다.

## Drive

모든 drive 명령은 `<기능> <단계>` 를 받아 요청을 `evidence/<기능>/<NN>-<단계>.req.txt`, 응답을 `.res.txt` 로 남긴다. `<기능>` 은 [features/](features/README.md) 의 파일 이름(확장자 빼고)을 쓴다.

| 명령 | 사용자 경로 |
|---|---|
| `$V hook <기능> <단계> [--app 패키지] "<알림 본문>"` | 폰(MacroDroid)이 보내는 `POST /hook/notifications` (가짜 훅 키) |
| `$V api <기능> <단계> <METHOD> <경로> ['<json>']` | internal REST (`/api/ledger/*`, `/api/crawls/*`) |
| `$V mcp <기능> <단계> <도구> ['<json 인자>']` | internal MCP `POST /mcp` (initialize → tools/call). 응답은 SSE `data:` 줄 |
| `$V web <기능> <단계> <경로>` | external 웹 페이지를 로그인 없이 GET |
| `$V serve <html 파일>` | 크롤 대상 정적 페이지를 127.0.0.1 에 띄우고 주소를 출력 (같은 실행에서 다시 부르면 내용만 바꾼다) |
| `$V sql <기능> <단계> "SELECT …"` | 실행 폴더 H2 를 읽기 전용으로 조회 (부수 효과 확인. SELECT · WITH 만 받는다) |
| `$V note <기능> "<메모>"` | 무엇을 왜 했는지 `notes.txt` 에 |

기능별 레시피(정확한 본문 · 기대 결과)는 [features/README.md](features/README.md) 에서 고른다.

## Evidence

- 위치: `~/.cache/verify-toy/<run-id>/evidence/` — 저장소 밖이라 커밋되지 않고, `cleanup` 뒤에도 남는다. `cleanup` 이 앱 로그를 `evidence/logs/` 로 옮긴다.
- 증명 기준:
  - 실제 사용자 경로로 몬다 (웹훅 · REST · MCP). 서비스 메서드를 직접 부르거나 DB 에 써서 상태를 만들지 않는다. `sql` 은 읽기만 한다.
  - 행동과 그 결과 상태를 함께 남긴다: 요청 → 응답 → 다른 경로로 본 저장 상태 (REST 조회 + `sql`). 응답의 `{"status":"saved"}` 만으로는 증명이 아니다.
  - 부수 효과를 확인한다: `ledger_raw_messages` · `ledger_transactions` · `ledger_questions` · `notification_messages` · `crawl_histories` 행.
  - mock 은 쓰지 않는다. 텔레그램 · Claude · 구글은 꺼져 있는 상태로 검증하고, 그 경계 너머(메시지 발송, 답 해석)는 검증하지 않은 것으로 보고한다.
- 보고할 때 실행 id, 몬 기능 · 진입 경로, 증거 파일 경로, 검증 못 한 경로와 이유를 적는다. 다른 경로로 대신 확인한 것을 그 경로를 검증한 것으로 적지 않는다.

## Cleanup

```sh
$V cleanup
```

- 이 실행의 pid 파일에 적힌 pid 중 **이 실행 폴더의 jar(또는 이 실행의 fixture 포트 http.server)를 돌리는 것만** 끈다. 프로세스 이름으로 끄지 않는다. 확인되지 않은 pid 는 끄지 않고 경고한다.
- `instance/`(가짜 키 · H2 · jar)를 지운다. `evidence/` 는 남긴다.
- 실패한 시도 뒤에도 매번 한다. 끝나고 `pgrep -fl "verify-toy/<run-id>"` 가 비어 있는지 본다.

## Helpers

- `scripts/verify-toy` — 위 명령 전부. 의존: bash, curl, jq, python3, lsof, openssl, unzip, JDK 25. `sql` 은 bootJar 안의 H2 jar 를 꺼내 `org.h2.tools.Shell` 로 붙는다 (H2 `AUTO_SERVER` 라 앱이 떠 있어도 된다).

## 기능 맵 유지

앱이 바뀌면 `features/` 를 고친다. `/pstack:maintain-verification-skill` 로 맵이 앱과 맞는지 점검한다.
