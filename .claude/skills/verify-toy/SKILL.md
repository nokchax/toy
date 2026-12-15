---
name: verify-toy
description: toy (텔레그램 크롤 봇 · 가계부) 를 운영과 떨어진 로컬 인스턴스(verify 프로필)로 띄워 사용자 경로로 몰고 증거를 남긴다. 결제 알림 웹훅(web /hook/notifications) → 원문 · 결제 · 질문 · 외화 환산(가짜 환율 서버), api REST · MCP, 크롤러 실행(http · 원격 브라우저) → 알림 큐, web 화면 캡처(Playwright), 텔레그램 봇 명령(가짜 업데이트)을 확인할 때 쓴다. "실제 앱에서 되는지 보여 줘", 변경 후 동작 증명, PR 전 수동 확인에 쓴다. 운영 서버 · 운영 DB · 실제 텔레그램 봇에는 절대 붙지 않는다.
---

# verify-toy

toy 의 네 앱(`web` · `api` · `bot` · `crawler`)을 **빈 실행 폴더**에서 `java -jar` 로 띄우고, 사용자가 쓰는 경로(웹훅 · REST · MCP)로 몰아 결과와 DB 부수 효과를 증거로 남긴다. 모든 단계는 `scripts/verify-toy` 하나로 한다. 저장소 루트에서 실행한다.

```sh
V=.claude/skills/verify-toy/scripts/verify-toy
$V help
```

## 격리 규칙 (먼저 읽는다)

- **`./gradlew :<앱>:bootRun` 을 쓰지 않는다.** bootRun 은 저장소 루트에서 돌아서 루트의 진짜 `.env`(운영 키 · 토큰)와 `./data` H2 를 읽는다. 이 스킬은 bootJar 를 실행 폴더로 복사해 그 폴더에서 띄운다.
- 앱은 `env -i` 로 띄운다. 셸의 `DB_URL` · `TOY_*` 는 넘어가지 않는다. 넣는 값은 `local,verify` 프로필, `SERVER_ADDRESS=127.0.0.1`, 실행마다 새로 만든 가짜 키(`verify-hook-…`, `verify-api-…`), 가짜 네이버 client id, 로컬 가짜 환율 서버 주소, 로컬 가짜 구글 캘린더 주소와 실행마다 새로 만든 일회용 서비스 계정 키뿐이다. 텔레그램 토큰 · Anthropic · OpenSearch 값은 비운다.
- `verify` 프로필은 앱 코드에 있다 (`common/.../config/VerifyProfile.kt`). 켜지면 web 은 루프백 요청을 로그인 없이 owner 로 들이고, bot 은 127.0.0.1 에 가짜 텔레그램 업데이트 입구를 연다. 앱은 `dev` · `prod` 프로필, H2 가 아닌 DB, 루프백이 아닌 `server.address` 와 함께면 **빈을 만들기 전에** 시작을 거부한다 (DB · Flyway 에 손대지 않음). 운영(프로필 `dev`)에서는 로그인 벽이 그대로이고 bot 입구가 없다는 것을 테스트가 고정한다 (`WebApplicationTest`, `BotApplicationTest`, `VerifyProfileGuardTest`).
- DB 는 실행 폴더의 H2 파일(`instance/data/toy.mv.db`) 하나다. MySQL · NAS · 운영 MCP(`mcp__toy__*` 도구)는 쓰지 않는다. **세션에 붙어 있는 `toy` MCP 서버는 운영이다. 검증에 쓰지 않는다.** MCP 검증은 `$V mcp` 로 로컬 api 에만 한다.
- 크롤 대상은 `$V serve` 로 띄운 127.0.0.1 정적 페이지만 쓴다. 외부 사이트를 긁지 않는다. 원격 브라우저(컨테이너)에서는 같은 페이지를 `http://host.docker.internal:<포트>/…` 로 연다.
- 환율: `launch` 가 가짜 환율 서버(`scripts/fake-fx.py`, 1 USD = 1400원)를 127.0.0.1 에 띄우고 `TOY_LEDGER_FX_BASE_URL` 을 그리로 돌린다. 외화 결제도 외부(Frankfurter)로 나가지 않는다. 받은 요청은 `$V fx-log` 로 본다.
- 구글 캘린더: `launch` 가 가짜 구글 캘린더(`scripts/fake-gcal.py`)를 127.0.0.1 에 띄우고 `TOY_CALENDAR_BASE_URL` 을 그리로 돌린다. 일회용 서비스 계정 키의 `token_uri` 도 이 서버라 토큰 발급도 구글에 닿지 않는다. 캘린더 `verify-calendar` 에는 한국 시간 오늘 기준 고정 일정(6일 전 치과, 3일 전 회식, 어제~오늘 출장, 오늘 점심 약속, 3일 뒤 공연, 10~11일 뒤 휴가)이 있고 공휴일 캘린더는 비어 있다. 읽기만 한다 (일정 추가 · 수정 · 삭제는 405). 받은 요청은 `$V gcal-log` 로 본다.
- kafka: 기본은 비워서 앱이 알림을 알림 큐(`notification_messages`)에 PENDING 으로 쌓는다. kafka 경로를 볼 때만 이 맥에 띄운 브로커를 `VERIFY_TOY_KAFKA=localhost:<포트> $V launch …` 로 준다. NAS 공용 kafka 에 붙으면 운영 bot 이 verify 알림을 실제로 보내므로 `launch` 가 루프백이 아닌 주소를 거부한다.
- 화면 캡처(`$V shot`)는 127.0.0.1 밖으로 나가는 요청(구글 웹 폰트 등)을 막고 막은 주소를 `*.blocked.txt` 에 남긴다. 그래서 캡처의 글꼴은 대체 글꼴이다.
- 실행이 여러 개 동시에 돌아도 된다. 포트는 빈 포트를 고르고 실행 폴더가 따로다. 단, `$V` 는 `~/.cache/verify-toy/current` 가 가리키는 마지막 실행을 조작한다. 다른 실행을 다루려면 `VERIFY_TOY_RUN=<id>` 를 준다. 이 스킬이 띄우지 않은 인스턴스(사람이 띄운 bootRun, NAS)는 몰지 않는다.

## Launch

```sh
$V build                       # 네 앱 bootJar. 일부만: $V build web api
$V launch                      # 기본: web api. 네 앱 모두: $V launch web api bot crawler
$V launch web api crawler --browser   # 원격 브라우저(compose 의 browser)도 띄운다 (-fetch browser 크롤)
```

- `--browser`: 저장소 `compose.yaml` 의 `browser` 서비스만 이 실행 전용 compose 프로젝트(`verify-toy-<run-id>`)로 띄운다 (`docker compose up -d browser`). 저장소 `.env` 대신 가짜 값 파일(`instance/compose/fake.env`)을 `--env-file` 로 준다. 앱 · DB 등 다른 서비스는 띄우지 않는다. docker 가 필요하다 (이 맥: `colima start`). compose 가 컨테이너 이름(`toy-browser`)과 포트(127.0.0.1:4444)를 고정하므로 이미 떠 있으면 충돌로 멈춘다. 그때는 그 컨테이너가 누구 것인지 확인하고, 이 실행 것이 아니면 건드리지 않는다.

- JDK 25 가 필요하다. 셸의 `JAVA_HOME` 이 25 가 아니면 `/opt/homebrew/opt/openjdk@25` 를 쓴다 (`VERIFY_TOY_JAVA_HOME` 으로 지정 가능).
- 실행 폴더: `~/.cache/verify-toy/<run-id>/` (`VERIFY_TOY_HOME` 으로 바꿈). 그 안에 `instance/`(jar · H2 · 로그 · 가짜 키 `verify.env`)와 `evidence/`.
- 준비 = 각 앱 로그에 `Started <App>ApplicationKt` 가 찍히고(Flyway 마이그레이션 · 기본 템플릿 시드가 끝난 뒤) web · api 는 `/health` 가 200. 빈 DB 에서 시작하고 시드 데이터(알림 템플릿 11개, 메신저 제외 필터)는 마이그레이션이 넣는다. 첫 시작은 앱마다 10초 안팎.
- `launch` 는 준비되지 않으면 그 앱 로그 끝 40줄을 보여 주고 멈춘다. 그 뒤에도 `$V cleanup` 을 한다.

## Doctor

```sh
$V doctor
```

읽기 전용. 하나라도 `FAIL` 이면 몰지 않고 원인부터 본다. 보는 것:
- 실행 폴더에 `.env` 가 없다 (저장소 `.env` 를 읽지 않음)
- 앱마다 pid 가 살아 있고 **이 실행 폴더의 jar** 를 돌린다, `local` · `verify` 프로필, Flyway 가 연 DB 가 `jdbc:h2:file:./data/toy` (MySQL 이면 FAIL)
- web · api 는 그 포트를 그 pid 가 **127.0.0.1 에만** 열고 `/health` 200
- bot 은 `텔레그램에 연결하지 않음` 로그 (토큰이 비어 있음), 가짜 업데이트 입구를 그 pid 가 127.0.0.1 에만 연다
- 가짜 환율 서버가 살아 있고 환율 주소가 127.0.0.1
- `--browser` 면 `toy-browser` 컨테이너의 compose 프로젝트 라벨이 이 실행 것이고 `/status` 가 ready
- 빌드 커밋과 지금 HEAD. `(작업 트리에 안 올린 변경 있음)` 이면 jar 가 커밋 안 된 코드를 포함할 수 있다. 고친 뒤에는 `$V build` 를 다시 한다.

## Drive

모든 drive 명령은 `<기능> <단계>` 를 받아 요청을 `evidence/<기능>/<NN>-<단계>.req.txt`, 응답을 `.res.txt` 로 남긴다. `<기능>` 은 [features/](features/README.md) 의 파일 이름(확장자 빼고)을 쓴다.

| 명령 | 사용자 경로 |
|---|---|
| `$V hook <기능> <단계> [--app 패키지] "<알림 본문>"` | 폰(MacroDroid)이 보내는 `POST /hook/notifications` (가짜 훅 키) |
| `$V api <기능> <단계> <METHOD> <경로> ['<json>']` | api REST (`/api/ledger/*`, `/api/crawls/*`) |
| `$V mcp <기능> <단계> <도구> ['<json 인자>']` | api MCP `POST /mcp` (initialize → tools/call). 응답은 SSE `data:` 줄 |
| `$V web <기능> <단계> <경로>` | web 앱 페이지 GET (verify 프로필이라 owner 로 열림) |
| `$V shot <기능> <단계> <경로> [폭] [높이]` | web 화면을 Playwright(설치된 Google Chrome)로 열어 `.png` · `.aria.txt` · `.blocked.txt`. 기본 폭 430 (휴대폰) |
| `$V tg <기능> <단계> "/명령 …"` · `--reply-to <id>` · `--callback "<데이터>" <메시지 id>` | 텔레그램 사용자가 보낸 글 · 답장 · 버튼을 가짜 업데이트로 bot 에 넣고, 봇이 보냈을 답(`sendMessage` · `editMessageText`)을 JSON 으로 받는다. 발송 없음 |
| `$V fx-log <기능> <단계>` | 가짜 환율 서버가 받은 요청 (외부 대신 여기로 왔다는 증거) |
| `$V gcal-log <기능> <단계>` | 가짜 구글 캘린더가 받은 요청 (구글 대신 여기로 왔다는 증거) |
| `$V serve <html 파일> [이름]` | 크롤 대상 정적 페이지를 127.0.0.1 에 `<이름>`(기본 `index.html`)으로 띄우고 주소를 출력 (같은 이름으로 다시 부르면 내용만 바꾼다) |
| `$V sql <기능> <단계> "SELECT …"` | 실행 폴더 H2 를 읽기 전용으로 조회 (부수 효과 확인. SELECT · WITH 만 받는다) |
| `$V note <기능> "<메모>"` | 무엇을 왜 했는지 `notes.txt` 에 |

기능별 레시피(정확한 본문 · 기대 결과)는 [features/README.md](features/README.md) 에서 고른다.

## Evidence

- 위치: `~/.cache/verify-toy/<run-id>/evidence/` — 저장소 밖이라 커밋되지 않고, `cleanup` 뒤에도 남는다. `cleanup` 이 앱 로그를 `evidence/logs/` 로 옮긴다.
- 증명 기준:
  - 실제 사용자 경로로 몬다 (웹훅 · REST · MCP · 화면 · 텔레그램 업데이트). 서비스 메서드를 직접 부르거나 DB 에 써서 상태를 만들지 않는다. `sql` 은 읽기만 한다.
  - verify 프로필이 바꾸는 것은 두 입구뿐이다: 화면의 로그인 단계(네이버 OAuth)와 텔레그램 수신 · 발송. 그 뒤의 처리(화면 데이터, 명령 처리기)는 운영과 같다. 네이버 로그인 자체와 실제 텔레그램 발송은 이 스킬로 검증하지 않는다.
  - 행동과 그 결과 상태를 함께 남긴다: 요청 → 응답 → 다른 경로로 본 저장 상태 (REST 조회 + `sql`). 응답의 `{"status":"saved"}` 만으로는 증명이 아니다.
  - 부수 효과를 확인한다: `ledger_raw_messages` · `ledger_transactions` · `ledger_questions` · `notification_messages` · `crawl_histories` 행.
  - mock 은 경계에만 쓴다: 환율 API 는 가짜 환율 서버, 텔레그램은 가짜 업데이트 입구. Claude · 구글은 꺼져 있는 상태로 검증하고, 그 경계 너머(실제 발송, 답 해석)는 검증하지 않은 것으로 보고한다.
- 보고할 때 실행 id, 몬 기능 · 진입 경로, 증거 파일 경로, 검증 못 한 경로와 이유를 적는다. 다른 경로로 대신 확인한 것을 그 경로를 검증한 것으로 적지 않는다.

## Cleanup

```sh
$V cleanup
```

- 이 실행의 pid 파일에 적힌 pid 중 **이 실행 폴더의 jar(또는 이 실행 포트의 fixture http.server · fake-fx.py)를 돌리는 것만** 끈다. 프로세스 이름으로 끄지 않는다. 확인되지 않은 pid 는 끄지 않고 경고한다.
- `--browser` 로 띄웠으면 이 실행의 compose 프로젝트만 `docker compose -p verify-toy-<run-id> down` 으로 내린다 (브라우저 로그는 `evidence/logs/browser.log`). colima 자체는 끄지 않는다.
- `instance/`(가짜 키 · H2 · jar)를 지운다. `evidence/` 는 남긴다.
- 실패한 시도 뒤에도 매번 한다. 끝나고 `pgrep -fl "verify-toy/<run-id>"` 가 비어 있는지 본다.

## Helpers

- `scripts/verify-toy` — 위 명령 전부. 의존: bash, curl, jq, python3, lsof, openssl, unzip, JDK 25. `--browser` 는 docker + compose, `shot` 은 node + Google Chrome. `sql` 은 bootJar 안의 H2 jar 를 꺼내 `org.h2.tools.Shell` 로 붙는다 (H2 `AUTO_SERVER` 라 앱이 떠 있어도 된다).
- `scripts/fake-fx.py <포트> <기록 파일> [환율]` — Frankfurter 응답 모양의 가짜 환율 서버. `launch` 가 띄운다.
- `scripts/shot.mjs <url> <출력 접두어> [폭] [높이]` — `shot` 이 쓴다. 처음 부를 때 `playwright-core` 를 `~/.cache/verify-toy/tools/` 에 설치한다 (저장소 밖, 브라우저는 내려받지 않고 설치된 Chrome 을 쓴다).

## 기능 맵 유지

앱이 바뀌면 `features/` 를 고친다. `/pstack:maintain-verification-skill` 로 맵이 앱과 맞는지 점검한다.
