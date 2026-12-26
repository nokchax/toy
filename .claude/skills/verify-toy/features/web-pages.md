# web 앱 화면

web 앱은 가계부(`/ledger`: 한 달 합계 · 분류별 비중 "어디에 썼나요" · 달력 · 결제 내역 · 월별 막대 "달마다"), 캘린더(`/calendar`), 습관(`/habits`), 할 일(`/todos`), 크롤(`/crawls`), 테마(`/theme`) 화면을 연다. 운영에서는 모든 화면이 네이버 로그인(허용한 회원 id 만) 뒤에 있다. 로그인은 허용한 사람인지 보는 문지기일 뿐이고, 화면 데이터는 로그인한 사람이 아니라 owner chat id 로 찾는다. 검증 인스턴스(`verify` 프로필)는 이 문지기만 건너뛰어 루프백 요청을 owner 로 들인다.

## Sub-features

- `web-login-wall` 운영(verify 없음)에서 로그인 없이 화면 주소를 열면 302 → `/login`.
- `web-ledger` `/ledger` 합계 · 분류별 비중 · 달력 · 결제 내역 · 달마다 막대.
- `web-other` `/habits` · `/crawls` · `/calendar` 화면.
- `web-todo` `/todos` 추가 · 동그라미를 눌러 완료 · 되돌리기 · 글을 눌러 고치기.
- `web-install` 홈 화면에 추가하면 브라우저 줄 없이 열리고, 상태 표시줄 색이 테마 바탕색을 따른다.
- `web-verify-guard` verify 프로필은 운영 설정과 함께 켜지지 않는다.

## How to get to it (user POV)

- 운영: 브라우저로 web 주소를 연다 → 네이버 로그인 → 첫 화면 `/ledger`, 휴대폰에서는 좌우로 밀어 탭 이동.
- 검증 인스턴스: `http://127.0.0.1:<web 포트>/ledger` 를 바로 연다 (로그인 없음).

## Driving it with verify-toy

Preconditions:

- `$V launch web api`, `$V doctor` 가 모두 `ok`.
- 화면에 보일 데이터: [결제 알림 수신](./ledger-ingest.md) 의 **알림 보내기** (원화) 와 **외화 결제** (USD) 를 먼저 한다. 습관 · 크롤 화면은 [텔레그램 봇 명령](./bot-commands.md) · [크롤](./crawl.md) 뒤에 보면 내용이 있다.

- **로그인 없이 열림.** `$V web web-pages ledger /ledger` → `HTTP/1.1 200` (운영이면 302).
- **가계부 · 통계 화면 (`web-ledger`).** 휴대폰 폭: `$V shot web-pages ledger /ledger`, 데스크톱: `$V shot web-pages ledger-desktop /ledger 1280 900`. 출력 `status 200 final http://127.0.0.1:<포트>/ledger title 가계부 <년> <월>월 · Sandbox`. `<NN>-ledger.png` 에 합계(보낸 금액, 외화는 환산 원화), "어디에 썼나요" 막대, 달력 칸의 금액, 결제 내역(`12.99 USD ≈18,186원`), "달마다" 막대. `<NN>-ledger.aria.txt` 에 `navigation "메뉴"`, `heading "어디에 썼나요"`, 합계 글자.
- **나머지 화면 (`web-other`).** `$V shot web-pages habits /habits`, `$V shot web-pages crawls /crawls`, `$V shot web-pages calendar /calendar`. 각각 `status 200`, 제목 `습관 · Sandbox` · `크롤 · Sandbox` · 캘린더.
- **할 일 (`web-todo`).** [텔레그램 봇 명령](./bot-commands.md) 의 `/td add` 나 `$V mcp web-pages todo-add todo_add '{"content":"verify 우유"}'` 뒤에 `$V shot web-pages todos /todos` → `남은 할 일` 과 줄마다 완료 버튼. 완료: `$V shot web-pages todos-done /todos 430 932 --click '.todo-done'` → `verify 우유 완료했어요` 와 `되돌리기`, 목록에서 빠진다. 고치기 칸: `$V shot web-pages todos-edit /todos 430 932 --click '.todo-edit summary'` → 그 할 일만 입력 칸 · 저장이 열리고 완료되지 않는다. 저장 확인: `$V sql web-pages todos "SELECT id, content, done_at FROM todos"`.
- **캘린더 일정 · 지난 일정 (`web-other`).** 일정은 가짜 구글 캘린더(SKILL.md)의 오늘 기준 고정 일정이다. `$V shot web-pages calendar /calendar` 의 `<NN>-calendar.aria.txt` 에서 `heading "일정"` 아래 첫 날이 `<오늘> · 오늘` (출장 · 점심 약속), 그 뒤 공연 · 휴가. `heading "지난 일정"` 아래에 3일 전(회식) · 6일 전(치과)이 최근 날부터. 어제~오늘 출장은 오늘 끝나므로 지난 일정에 나뉘지 않고 위 목록의 오늘에만 있다. 이 달 초라 지난 날이 이 달에 없으면 지난 일정 섹션이 없다 (정상). 지난 날 누르기: `$V shot web-pages calendar-click-past /calendar 430 932 --click 'a.cal-day[href="#d-<6일 전 날짜>"]'` → 출력 `final …/calendar#d-<날짜> … clicked …`, `.png` 에 지난 일정의 그 날 묶음이 강조(옅은 파란 바탕)되어 보인다. 진행 중 일정의 지난 날 누르기: `$V shot web-pages calendar-click-ongoing /calendar 430 932 --click 'a.cal-day[href="#d-<오늘>"] >> nth=0'` (어제 칸. 어제 칸 · 오늘 칸 모두 `#d-<오늘>`) → `final …#d-<오늘>`, 오늘 묶음(출장)이 강조된다. `$V gcal-log web-pages calendar-gcal` 에 `POST /token` 과 `GET /calendar/v3/calendars/verify-calendar/events?…` — 구글이 아니라 가짜 서버로 왔다.
- **앱으로 추가 (`web-install`).** `$V web web-pages manifest /manifest.json` → `HTTP/1.1 200`, `"display": "standalone"`. 설치 가능 여부는 Chrome DevTools 의 Application → Manifest 에 설치 오류가 없는지, Service workers 에 `sw.js` 가 activated 인지 본다. `/theme` 에서 카드를 누르면 `meta[name=theme-color]` 가 바탕색과 같은 값으로 바뀐다. 로그인 없이 열리는 것은 `./gradlew :web:test --tests '*InstallableAppTest*'` 로 고정돼 있다.
- **막은 요청.** `<NN>-*.blocked.txt` 에 `https://fonts.googleapis.com/...` (웹 폰트). 127.0.0.1 밖으로 나간 요청은 없다.
- **운영 보호 (`web-login-wall` · `web-verify-guard`).** 테스트로 고정돼 있다: `./gradlew :web:test --tests '*WebApplicationTest*'` (verify 없으면 `/ledger` · `/calendar` · `/habits` · `/todos` · `/crawls` · `/theme` 가 302 → `/login`), `./gradlew :common:test --tests '*VerifyProfileGuardTest*'` (dev · prod 프로필, MySQL, 루프백이 아닌 주소면 시작 거부). 실제 jar 로 보려면 `SPRING_PROFILES_ACTIVE=local,verify,prod` 또는 `SERVER_ADDRESS=0.0.0.0` 로 web jar 를 띄워 `verify 프로필은 …(운영 보호)` 로 멈추고 Flyway · Hikari 로그가 없는지 본다.

## Gotchas

- verify 프로필이 건너뛰는 것은 로그인(네이버 OAuth)뿐이다. 네이버 로그인 · 허용 id 검사 자체는 이 스킬로 검증하지 않는다 (`NaverUserServiceTest` 가 단위로 본다). 운영 화면에 실제로 들어가 보는 것은 사람이 한다.
- `/oauth2/authorization/naver` 는 실제 nid.naver.com 으로 보낸다. 따라가지 않는다.
- 로그인 없이 들이는 것은 루프백 요청뿐이고, 앱이 `server.address=127.0.0.1` 이 아니면 뜨지 않는다. `launch` 가 `SERVER_ADDRESS=127.0.0.1` 을 넣는다.
- 캡처는 웹 폰트를 막아서 대체 글꼴로 그려진다. 글꼴 · 정확한 픽셀이 아니라 내용과 배치를 본다.
- 첫 `shot` 은 `playwright-core` 를 `~/.cache/verify-toy/tools/` 에 설치한다 (npm 레지스트리에서 받음). Google Chrome 이 설치돼 있어야 한다.
- 캘린더 화면의 일정은 가짜 구글 캘린더에서 온다. 실제 구글 캘린더 연동(서비스 계정 인증 · 공휴일 캘린더 내용)은 이 스킬로 검증하지 않는다.
- `shot --click` 은 누른 뒤 보이는 화면(뷰포트)만 찍는다. 누른 곳이 페이지 끝 가까이면 그 묶음이 화면 맨 위가 아니라 아래쪽에 보인다.
- 화면의 "통계에서 빼기" 스위치 · 탭 밀기는 브라우저 스크립트(ledger-stats.js · ledger-filter.js · swipe.js)라 캡처만으로는 동작을 보지 않는다. 필요하면 `scripts/shot.mjs` 를 고쳐 클릭 단계를 넣는다.
