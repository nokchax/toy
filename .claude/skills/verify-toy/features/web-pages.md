# external 웹 화면

external 앱은 가계부(`/ledger`), 캘린더(`/calendar`), 습관(`/habits`), 크롤(`/crawls`), 테마(`/theme`) 웹 화면을 연다. 모든 화면은 네이버 로그인(허용한 회원 id 만) 뒤에 있고, 로그인하지 않은 요청은 `/login` 으로 보낸다. `/login` 은 "네이버로 로그인" 링크 하나를 보여 준다.

## Sub-features

- `web-login-wall` 로그인 없이 화면 주소를 열면 302 → `/login`.
- `web-login-page` `/login` 에 `네이버로 로그인` 링크(`/oauth2/authorization/naver`).
- `web-ledger` `/ledger` 한 달 합계 · 월별 막대 · 분류별 · 결제 목록 (로그인 필요).
- `web-other` `/calendar` · `/habits` · `/crawls` · `/theme` (로그인 필요).

## How to get to it (user POV)

- 브라우저로 external 주소를 연다 → 네이버 로그인 → 첫 화면 `/ledger`, 휴대폰에서는 좌우로 밀어 탭 이동.

## Driving it with verify-toy

Preconditions:

- `$V launch external internal`, `$V doctor` 가 모두 `ok`.

- **로그인 벽 (`web-login-wall`).** `$V web web-pages ledger /ledger`. `HTTP/1.1 302`, `Location: http://127.0.0.1:<포트>/login`. `/calendar` · `/habits` · `/crawls` 도 같다.
- **로그인 화면 (`web-login-page`).** `$V web web-pages login /login`. `HTTP/1.1 200`, 본문에 `<a class="naver-login" href="/oauth2/authorization/naver">` 와 `네이버로 로그인`.
- **가계부 화면 (`web-ledger`) · 나머지 (`web-other`).** 로컬에서 몰 수 없다. 보고에 "로그인 필요 (네이버 OAuth), 로컬 검증 불가" 로 적는다.

## Gotchas

- 검증 인스턴스의 네이버 client id 는 가짜(`verify-fake-client`)다. external 은 client id 가 비어 있으면 뜨지 않아서 넣은 값이다. `/oauth2/authorization/naver` 를 따라가면 실제 nid.naver.com 으로 나간다. 따라가지 않는다.
- 로그인 화면을 우회하는 테스트 전용 경로 · 프로필을 만들어 화면을 보지 않는다. 화면 내용은 단위 테스트(`external/src/test`)와 사람이 운영 화면을 보는 것으로 확인한다.
- 화면에 나오는 숫자를 확인하고 싶으면 같은 데이터를 internal `GET /api/ledger/summary` · `GET /api/ledger/month` 로 본다. 이것은 화면 검증이 아니라 데이터 검증으로 보고한다.
