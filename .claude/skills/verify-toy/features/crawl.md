# 크롤 등록과 주기 실행

사용자는 페이지 주소와 selector 로 크롤을 등록하고(bot `/cr add`, api REST · MCP), crawler 앱이 매분 실행할 크롤을 골라 페이지를 가져와 항목을 뽑고 새 항목이 생기면 알림 큐(`notification_messages`)에 넣는다. bot 이 큐를 텔레그램으로 보낸다. 실행마다 `crawl_histories` 에 결과가 남는다.

## Sub-features

- `crawl-preview` 등록 전에 그 주소 · selector 로 뽑히는 항목을 본다.
- `crawl-register` 등록하면 지금 보이는 항목이 기준값이 되고 다음 실행 시각이 잡힌다.
- `crawl-run` crawler 가 주기에 맞춰 실행하고 새 항목만 알린다. kafka 를 안 주면(기본) 알림 큐에 `PENDING` 으로 쌓이고, `VERIFY_TOY_KAFKA` 를 주면 `toy.notifications` 토픽에 key = chatId, value = 본문, `crawlId` 헤더로 실린다.
- `crawl-queue` bot 이 큐를 보낸다 (텔레그램 필요).
- `crawl-browser` `-fetch browser` 크롤: JS 로 내용을 그리는 페이지를 원격 브라우저(compose 의 `browser`)로 가져온다.

## How to get to it (user POV)

- bot: `/cr add <이름> <url> <selector> [-cron 10m] …`, `/cr cron <id> 1m`.
- api REST: `POST /api/crawls/preview`, `POST /api/crawls`, `PUT /api/crawls/{id}/cron`, `GET /api/crawls/{id}/history`, `POST /api/crawls/{id}/run`.
- MCP: `preview_crawl` · `register_crawl` · `change_crawl_cron` · `crawl_history` · `run_crawl`.
- web `/crawls` 목록 · 상세 (로그인 필요).

## Driving it with verify-toy

Preconditions:

- `$V launch web api bot crawler` (crawler 가 주기 실행, bot 은 텔레그램 없이 뜬다). `$V doctor` 가 모두 `ok`.
- 크롤 대상 정적 페이지 (저장소 밖, 예: 스크래치 폴더에 `fixture.html`):
  `<!doctype html><html><body><ul><li class="deal">verify 상품 A 10,000원</li><li class="deal">verify 상품 B 20,000원</li></ul></body></html>`

- **대상 페이지 띄우기.** `URL=$($V serve fixture.html)`. `http://127.0.0.1:<포트>/index.html` 이 출력된다.
- **미리보기 (`crawl-preview`).** `$V api crawl preview POST /api/crawls/preview "{\"url\":\"$URL\",\"selector\":\"li.deal\"}"`. HTTP 200, `"total":2`, 항목 `verify 상품 A 10,000원` · `verify 상품 B 20,000원`.
- **등록 (`crawl-register`).** `$V api crawl register POST /api/crawls "{\"name\":\"verify-deals\",\"url\":\"$URL\",\"selector\":\"li.deal\",\"cron\":\"10m\"}"`. HTTP 201, `"crawl":{"id":<id>,…,"active":true,"nextRunAt":…}`.
- **새 항목 만들기.** 페이지에 항목 하나를 더한 파일(`verify 상품 C 30,000원`)로 `$V serve fixture2.html` (같은 주소, 내용만 바뀜).
- **주기 실행 (`crawl-run`).** 주기를 1분으로: `$V api crawl cron PUT /api/crawls/<id>/cron '{"cron":"1m"}'` → `"cron":"0 */1 * * * *"`. 다음 분이 지나고(최대 70초) `$V api crawl history GET /api/crawls/<id>/history` 에 `"status":"SUCCESS","itemCount":3,"newCount":1`. crawler 로그(`instance/logs/crawler.log`)에 `크롤 성공: 항목 3개, 알림 1개`.
- **알림 큐.** `$V sql crawl queue "SELECT id, crawl_id, status, retry_count, LEFT(body, 100) body FROM notification_messages ORDER BY id"`. `PENDING` 한 줄, 본문 `🔔 [verify-deals] 새 항목 1개 … verify 상품 C 30,000원`.

브라우저 크롤 (`crawl-browser`). Preconditions: `$V launch web api crawler --browser`, doctor 의 `browser 컨테이너가 이 실행의 compose 프로젝트` · `browser /status ready` 가 `ok`. JS 로 항목을 그리는 페이지 (charset 을 꼭 넣는다):
`<!doctype html><html><head><meta charset="utf-8"></head><body><ul id="deals"></ul><script>for (const t of ['verify JS 상품 A 11,000원','verify JS 상품 B 22,000원']) { const li = document.createElement('li'); li.className = 'deal'; li.textContent = t; document.getElementById('deals').appendChild(li) }</script></body></html>`

- **페이지 띄우기.** `URL=$($V serve js-fixture.html js.html)` (이름을 주어 다른 크롤의 `index.html` 을 덮지 않는다), 컨테이너에서 볼 주소 `BURL=http://host.docker.internal:<같은 포트>/js.html`.
- **http 로는 안 보임.** `$V api browser-crawl preview-http POST /api/crawls/preview "{\"url\":\"$URL\",\"selector\":\"li.deal\"}"` → HTTP 400 `selector 에 걸리는 항목이 없다옹`.
- **브라우저로는 보임.** `$V api browser-crawl preview-browser POST /api/crawls/preview "{\"url\":\"$BURL\",\"selector\":\"li.deal\",\"fetchMethod\":\"BROWSER\"}"` → `"total":2`, `verify JS 상품 A 11,000원` · `verify JS 상품 B 22,000원`.
- **등록 · 주기 실행.** `$V api browser-crawl register POST /api/crawls "{\"name\":\"verify-js-deals\",\"url\":\"$BURL\",\"selector\":\"li.deal\",\"fetchMethod\":\"BROWSER\",\"cron\":\"10m\"}"` → `"fetchMethod":"BROWSER"`. 항목 `verify JS 상품 C 33,000원` 을 더한 파일로 `$V serve <파일> js.html`, `PUT /api/crawls/<id>/cron '{"cron":"1m"}'`, 다음 분 뒤 `GET /api/crawls/<id>/history` 에 `"status":"SUCCESS","itemCount":3,"newCount":1`, crawler 로그에 `크롤 시작 (BROWSER)` · `크롤 성공: 항목 3개, 알림 1개`. 알림 큐에 `🔔 [verify-js-deals] 새 항목 1개 … verify JS 상품 C 33,000원`.

## Gotchas

- 크롤 대상은 `$V serve` 의 127.0.0.1 페이지만 쓴다. 실제 사이트 주소로 등록하면 crawler 가 매번 외부로 요청한다.
- 등록 직후 실행은 기준값을 잡는 것이라 알림이 없다. 새 항목 알림을 보려면 등록 뒤에 페이지를 바꾸고 다음 실행을 기다린다.
- `POST /api/crawls/{id}/run` (MCP `run_crawl`) 은 api 가 직접 실행한다. crawler 앱의 주기 실행을 증명하려면 cron 을 `1m` 으로 두고 기다린다. 둘을 섞어 보고하지 않는다.
- 큐의 `PENDING` 은 bot 이 텔레그램 없이 떠 있어서 보내지 않은 것이다 (README: 토큰 없이 띄우면 알림은 큐에 남는다). `crawl-queue` 발송은 로컬에서 검증하지 않는다.
- `-fetch browser` 크롤은 `launch --browser` 가 띄운 원격 브라우저(compose 의 `browser`, 127.0.0.1:4444)를 쓴다. docker 가 필요하다 (이 맥은 colima: `colima start`).
- 컨테이너 안의 브라우저에게 127.0.0.1 은 컨테이너 자신이다. 크롤 주소는 `host.docker.internal:<포트>` 로 준다 (colima · Docker Desktop 모두 호스트의 127.0.0.1 로 이어진다). 미리보기 · 등록을 하는 api · crawler 는 호스트에서 돌지만 페이지는 브라우저가 연다.
- `python3 -m http.server` 는 Content-Type 에 charset 을 붙이지 않는다. fixture 에 `<meta charset="utf-8">` 이 없으면 브라우저가 한글을 깨뜨려 읽는다 (http 가져오기는 UTF-8 로 읽어 괜찮다).
- 깨진 글자로 등록했다면 기준값이 깨진 항목이라, 고친 뒤 첫 실행에서 모든 항목이 "새 항목" 이 된다. 등록 전에 미리보기로 글자를 확인한다.
- `toy-browser` 컨테이너 이름과 4444 포트는 compose 가 고정한다. 사람이 로컬에서 `docker compose up -d browser` 로 띄워 둔 것이 있으면 `launch --browser` 가 충돌로 멈춘다. 남의 컨테이너는 내리지 않는다.
