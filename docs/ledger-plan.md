# 가계부 (ledger) 구현 계획

카드 결제 알림을 받아 지출을 자동으로 쌓고, 무엇을 샀는지는 주문내역에서 자동으로 채우거나 봇이 물어봐서 채운다.
가계부를 손으로 쓰지 않는 것이 목표다.

이 문서는 설계만 담는다. 아직 구현된 것은 없다.

## 원하는 동작

| 결제 | 동작 |
|---|---|
| 주문내역을 수집하는 판매처 (쿠팡 등) | 결제 알림 → 주문내역 자동 조회 → 품목 자동 기입. 질문 없음 |
| 위 판매처인데 결제와 주문을 못 맞춤 | 몇 번 다시 본 뒤 봇이 질문 |
| 수집하지 않는 곳 (식당 · 카페 · 편의점 등) | 결제 알림 → 봇이 바로 질문 |
| 묻지 않기로 한 곳 (교통 · 구독 등) | 기본 분류로 자동 기입. 질문 없음 |

자동으로 못 채운 결제는 반드시 봇 질문으로 넘어간다. 조용히 빈 채로 남지 않는다.

## 확정한 결정

| 항목 | 결정 | 이유 |
|---|---|---|
| 결제 수집 | 안드로이드 MacroDroid 가 결제 알림을 서버로 전송 | 문자 · 장문 문자 · 카드사 앱 푸시 · 알림톡을 모두 잡는다 |
| 수신 위치 | `web` 에 `POST /hook/notifications`, 전용 키 | `api` 는 집 밖에서 닿지 않는다. `web` 은 이미 HTTPS 로 공개돼 있다 |
| 품목 채우기 | 봇이 텔레그램으로 질문. 답은 텍스트 · 버튼 · 사진 | 오프라인 결제는 품목을 얻을 다른 방법이 없다 |
| 답 해석 | 클라우드 LLM API. `bot` 에서만 호출 | "아아랑 샌드위치, 아아는 동료꺼" 같은 답을 규칙으로 풀기 어렵다 |
| 주문내역 수집 | 지출이 큰 판매처만. NAS 에서 먼저 시도, 막히면 Mac | 판매처마다 수집기를 따로 만들어야 한다 |
| 코드 위치 | Entity 는 `common/domain/ledger`, 로직은 `common/ledger` | 새 Gradle 모듈을 만들지 않는다. 필요해지면 패키지째 옮긴다 |
| DB | 테이블 7개. 쓰는 단계에서 하나씩 추가 (원문 테이블은 `V6__ledger_raw_messages.sql`) | 배포한 마이그레이션은 고칠 수 없다 |

하지 않기로 한 것

- 카드사 · 은행 사이트 직접 크롤링 (보안 모듈, 인증서, 약관)
- 주문 확인 메일 파싱
- 수신 전용 앱 모듈을 새로 만드는 것 (NAS 메모리와 리버스 프록시 규칙이 더 든다. `web` 에는 컨트롤러와 필터만 두므로 나중에 옮기기 쉽다)

## 흐름

```
(A) 결제   폰 알림 ─▶ web /hook ─▶ 원문 저장 → 파싱 → 결제 생성 → 가맹점 정책에 따라
                                          ASK        → 질문 생성 (바로 물어봄)
                                          WAIT_ORDER → 주문내역 수집 대기, 질문은 재시도가 끝난 뒤
                                          NEVER      → 기본 분류로 채우고 끝
(B) 수집   crawler 매분 ─▶ 주문내역을 기다리는 결제가 있는 판매처만 수집 ─▶ 주문 · 품목 저장
                          → 금액 · 시각으로 결제와 매칭 → 맞으면 품목 연결, 대기 중인 질문 취소
(C) 질문   bot ─▶ 물어볼 시각이 된 질문 발송 (버튼 = 그 가맹점의 최근 답)
(D) 답     텍스트 · 버튼 · 사진 ─▶ 질문 찾기 ─▶ LLM 으로 구조화 ─▶ 품목 저장
```

- 수집 재시도: 결제 직후에는 주문내역에 안 보일 수 있다. 5분 · 30분 · 2시간 뒤에 다시 보고, 그래도 못 맞추면 질문한다.
- 주문 매칭: 가맹점의 주문 출처가 같고, 주문의 실결제 금액이 카드 금액과 같고, 시각 차이가 하루 이내인 것 중 가장 가까운 것. 후보가 여럿이면 연결하지 않고 질문한다.
- 답과 질문 연결: 질문 메시지에 답장하면 그 질문, 답장이 아니면 가장 최근에 물어본 미응답 질문. 질문이 아닌 메시지에 답장했거나 대기 중인 질문이 없으면 수동 입력으로 보고 결제를 새로 만든다 ("점심 김치찌개 9000원").
- 취소 알림: 원거래를 찾아 취소 시각을 찍는다. 못 찾으면 음수 금액으로 넣는다.
- 나중에 주문내역이 들어와도 이미 채워진 결제는 덮어쓰지 않는다.

## 코드 배치

```
common/src/main/kotlin/com/nokchax/toy/common/
  domain/ledger/               Entity · Enums · Repositories (domain/crawl 옆)
    LedgerRawMessage · LedgerMerchant · LedgerTransaction · LedgerItem
    LedgerQuestion · LedgerOrder · LedgerOrderSource
  ledger/                      로직
    NotificationParser         알림 원문 → 결제 정보: 필터(ledger_notification_filters) → DB 템플릿(ledger_notification_templates) 순서대로 맞추기
    NotificationTemplate       템플릿 문법 ({amount} {merchant} {*} …) → 정규식
    LedgerTemplateService      알림 템플릿 목록 · 추가 · 삭제
    LedgerTemplateProposalService  새 형식 초안(Claude, bot LedgerTemplateDraftJob) 저장 · 승인 · 거절
    LedgerIngestService        알림 수신: 원문 저장 → 파싱 → 결제 · 질문 생성
    LedgerOrderService         주문내역 저장 · 결제와 매칭
    LedgerAnswerService        답할 질문 찾기 · 품목 저장 · 수동 입력
common/src/main/resources/db/migration/V6__ledger_raw_messages.sql (이후 단계마다 다음 번호)
```

클래스 이름에 `Ledger` 를 붙인다 (`Order`, `Transaction` 은 Spring · JPA 에 이미 있는 이름이다).

### common 에 로직을 둘 때 지킬 것

모든 앱이 `com.nokchax.toy` 아래를 전부 스캔하므로 `common` 의 서비스는 네 앱 모두에서 빈으로 뜬다.

- LLM 호출을 넣지 않는다. 답 해석은 `bot` 이 하고 `LedgerAnswerService` 는 구조화된 품목 목록을 받아 저장만 한다. `common` 에 새 의존성을 만들지 않는다.
  - 예외: 외화 환산용 환율 조회(`FrankfurterFxRateClient`, JDK HttpClient)는 `common` 에 둔다. 결제를 받을 때(web) 바로 환산하기 위해서다. 실패분 재시도만 `bot` 이 한다.
- `@Scheduled` 를 넣지 않는다. 넣으면 네 앱이 모두 돌린다.
- 특정 앱에만 있는 설정을 요구하지 않는다. DB 와 `Clock` 만 쓴다.

### 앱별로 추가하는 것

| 앱 | 추가 | 부르는 서비스 |
|---|---|---|
| `web` | `POST /hook/notifications`, `/hook/**` 전용 필터 체인 (세션 · CSRF 끔, 키 검사) | `LedgerIngestService` |
| `bot` | 일반 메시지 · 사진 핸들러, 질문 발송, `/lg` 명령, LLM 답 해석 | `LedgerAnswerService` |
| `crawler` | 주문내역 수집 (7단계. NAS 에서 될 때) | `LedgerOrderService` |
| `api` | 주문내역 수신 API (7단계. Mac 수집기로 갈 때만) | `LedgerOrderService` |

### 지금 코드에서 고칠 곳 (bot)

- `BotRequest.parse` 는 `/` 로 시작하지 않으면 `null` 을 돌려주고 `TelegramBot.handle` 이 거기서 끝난다. 이 지점에서 텍스트와 사진을 가계부 핸들러로 넘긴다.
- 허용 채팅 검사가 `CommandDispatcher` 안에 있다. 가계부 경로에도 같은 검사를 넣는다.
- `TelegramSender.send` 가 보낸 메시지의 id 를 돌려주지 않는다. 답장을 질문에 이으려면 저장해야 하므로 돌려주게 바꾼다.
- 버튼 콜백은 이미 명령어 문자열로 들어온다. `/lg pick <질문id> <번호>`, `/lg skip <질문id>` 로 처리한다 (64바이트 제한).
- 질문은 버튼과 메시지 id 가 필요해서 `notification_messages` 를 거치지 않는다. `bot` 이 `ledger_questions` 를 직접 훑어 보낸다 (`NotificationDispatcher` 와 같은 방식). 수집 실패 같은 단순 알림은 기존 알림 큐를 쓴다.

## 수신 API

```
POST /hook/notifications
Authorization: Bearer <TOY_HOOK_API_KEY>
X-Source-App: <알림을 보낸 앱 이름>
Content-Type: text/plain

<알림 내용 그대로>
```

- 본문은 일반 텍스트로 받는다. 알림에 따옴표나 줄바꿈이 있으면 폰에서 JSON 을 만들 때 깨진다.
- 저장만 하고 데이터를 돌려주지 않는다. 응답은 성공 여부뿐이다.
- 키는 `TOY_INTERNAL_API_KEY` 와 다른 값이다. 폰에 둔 키가 새도 크롤 API · MCP 는 영향이 없고, 가계부도 가짜 결제가 들어올 뿐 읽히지 않는다.
- 본문 크기 상한과 접속자 IP 기준 분당 요청 수 제한을 둔다 (`forward-headers-strategy: native` 가 이미 켜져 있다).
- 같은 알림이 10분 안에 다시 오면(MacroDroid 재전송) `body_hash` 로 한 번만 저장한다. 10분이 지나 같은 글자가 오면 새 원문이다 (날짜 없는 알림은 같은 가게 · 같은 금액이면 글자가 같다).
- 파싱에 실패해도 원문은 저장하고 `FAILED` 로 남긴다. 파서를 고친 뒤 다시 돌린다.
- 리버스 프록시 규칙은 추가하지 않는다. 기존 규칙이 경로와 상관없이 `web` 으로 넘긴다. 규칙이나 DSM 방화벽에 IP · 국가 제한이 있으면 폰의 요청이 막히지 않는지 확인한다.

## 폰 설정 (MacroDroid)

1. 설치 후 알림 접근 권한 허용
2. 트리거: 기기 이벤트 → 알림 → 알림 수신. 앱은 결제 알림이 오는 앱만 고르고, 내용에 "승인" 이 들어간 것만 받는다
3. 액션: 웹 상호작용 → HTTP 요청. POST, 위 주소 · 헤더, 본문에 알림 내용 (변수는 입력란 옆 선택 버튼에서 고른다. 긴 알림은 펼친 전체 내용 변수를 쓴다)
4. 설정 → 애플리케이션 → MacroDroid → 배터리 → 제한 없음. 삼성 폰은 이걸 안 하면 며칠 뒤 조용히 멈춘다
5. 응답 코드가 실패면 몇 분 뒤 다시 보내도록 분기

알림 접근 권한은 모든 알림을 읽을 수 있으므로 2번의 앱 · 내용 조건을 꼭 좁힌다. 테스트는 공개 웹훅 사이트가 아니라 본인 서버로 한다.

## 테이블 (설계안. `ledger_raw_messages` 만 `V6` 으로 만들었다)

```sql
-- 받은 원문. 카드사 알림 형식이 제각각이라, 파서를 고친 뒤 다시 돌릴 수 있게 그대로 둔다
create table ledger_raw_messages
(
    id           bigint auto_increment primary key,
    chat_id      bigint        not null comment '주인 chat id',
    source       varchar(16)   not null comment 'NOTIFICATION',
    sender       varchar(64)   null comment '알림을 보낸 앱',
    body         varchar(4000) not null comment '원문',
    body_hash    varchar(64)   not null comment 'sha256(sender + body). 같은 알림이 두 번 들어오는 것을 막는다',
    received_at  datetime(6)   not null comment '받은 시각',
    parse_status varchar(16)   not null comment 'PENDING 파싱 전 | PARSED | IGNORED | FAILED',
    parse_error  varchar(1000) null comment '파싱 실패 사유',
    created_at   datetime(6)   not null,
    updated_at   datetime(6)   not null,
    constraint uk_ledger_raw_messages_hash unique (chat_id, body_hash)
);

-- 가맹점. 알림에 처음 찍힐 때 자동으로 생기고, 질문 정책과 기본 분류를 가진다
create table ledger_merchants
(
    id               bigint auto_increment primary key,
    chat_id          bigint       not null comment '주인 chat id',
    raw_name         varchar(128) not null comment '알림에 찍힌 가맹점명',
    display_name     varchar(64)  not null comment '묶어 볼 이름 (스타벅스강남점 → 스타벅스)',
    default_category varchar(32)  null comment '기본 분류',
    ask_policy       varchar(16)  not null comment 'ASK | NEVER | WAIT_ORDER',
    order_source     varchar(16)  null comment 'WAIT_ORDER 일 때 주문내역 출처 (COUPANG | NAVERPAY)',
    created_at       datetime(6)  not null,
    updated_at       datetime(6)  not null,
    constraint uk_ledger_merchants_name unique (chat_id, raw_name)
);

-- 결제 한 건. 모든 지출의 뼈대
create table ledger_transactions
(
    id                 bigint auto_increment primary key,
    chat_id            bigint         not null comment '주인 chat id',
    raw_message_id     bigint         null comment '원문 id (수동 입력이면 null)',
    merchant_id        bigint         null comment '가맹점 id (수동 입력이면 null 일 수 있다)',
    source             varchar(16)    not null comment 'NOTIFICATION | MANUAL',
    paid_at            datetime(6)    not null comment '결제 시각',
    amount             decimal(15, 2) not null comment '결제 금액. 원거래를 못 찾은 취소는 음수로 들어온다',
    currency           char(3)        not null comment 'KRW 등',
    payment_method     varchar(32)    null comment '카드 이름 · 끝자리, 현금은 CASH',
    installment_months int            not null comment '할부 개월 (일시불 0)',
    canceled_at        datetime(6)    null comment '취소 시각 (취소 알림이 원거래에 붙은 경우)',
    category           varchar(32)    null comment '대표 분류',
    memo               varchar(255)   null comment '메모 (동료 것, 선물 등)',
    detail_status      varchar(16)    not null comment 'PENDING 품목 미정 | FILLED | SKIPPED 안 묻거나 답 없음',
    created_at         datetime(6)    not null,
    updated_at         datetime(6)    not null
);

create index idx_ledger_transactions_paid on ledger_transactions (chat_id, paid_at);
create index idx_ledger_transactions_merchant on ledger_transactions (merchant_id, paid_at);

-- 주문내역에서 가져온 주문 한 건
create table ledger_orders
(
    id                bigint auto_increment primary key,
    chat_id           bigint         not null comment '주인 chat id',
    source            varchar(16)    not null comment 'COUPANG | NAVERPAY',
    external_order_id varchar(64)    not null comment '판매처의 주문 번호',
    ordered_at        datetime(6)    not null comment '주문 시각',
    paid_amount       decimal(15, 2) not null comment '실제 결제 금액 (쿠폰 · 포인트 뺀 값). 카드 결제와 이 값으로 맞춘다',
    transaction_id    bigint         null comment '맞춘 결제 id (아직 못 맞췄으면 null)',
    created_at        datetime(6)    not null,
    updated_at        datetime(6)    not null,
    constraint uk_ledger_orders_external unique (chat_id, source, external_order_id)
);

create index idx_ledger_orders_transaction on ledger_orders (transaction_id);

-- 품목. 답 · 사진 · 주문내역 어디서 왔든 여기 한곳에 모인다
create table ledger_items
(
    id             bigint auto_increment primary key,
    transaction_id bigint         null comment '결제 id. 주문내역에서 왔고 아직 결제와 못 맞췄으면 null',
    order_id       bigint         null comment '주문 id (주문내역에서 온 품목만)',
    name           varchar(255)   not null comment '품목 이름',
    quantity       int            not null comment '수량',
    amount         decimal(15, 2) null comment '이 품목에 쓴 금액 (모르면 null)',
    category       varchar(32)    null comment '분류',
    memo           varchar(255)   null comment '메모',
    source         varchar(16)    not null comment 'ANSWER | IMAGE | ORDER | MANUAL',
    created_at     datetime(6)    not null,
    updated_at     datetime(6)    not null
);

create index idx_ledger_items_transaction on ledger_items (transaction_id);
create index idx_ledger_items_order on ledger_items (order_id);

-- 봇이 물어볼 질문. 발송 큐 역할도 한다
create table ledger_questions
(
    id                  bigint auto_increment primary key,
    chat_id             bigint        not null comment '물어볼 chat id',
    transaction_id      bigint        not null comment '결제 id',
    status              varchar(16)   not null comment 'WAITING | ASKED | ANSWERED | SKIPPED | CANCELED',
    ask_at              datetime(6)   not null comment '물어볼 시각 (주문내역을 기다리는 가맹점은 수집 재시도가 끝난 뒤)',
    asked_at            datetime(6)   null comment '물어본 시각',
    telegram_message_id int           null comment '질문 메시지 id. 답장을 이 질문에 잇는다',
    answer_text         varchar(1000) null comment '받은 답 원문',
    answer_file_id      varchar(255)  null comment '답으로 받은 사진의 텔레그램 file id',
    answered_at         datetime(6)   null comment '답한 시각',
    last_error          varchar(1000) null comment '답 해석 실패 사유',
    created_at          datetime(6)   not null,
    updated_at          datetime(6)   not null,
    constraint uk_ledger_questions_transaction unique (transaction_id)
);

create index idx_ledger_questions_due on ledger_questions (status, ask_at);
create index idx_ledger_questions_message on ledger_questions (chat_id, telegram_message_id);

-- 주문내역 수집 상태. 수집 간격을 두고, 로그인이 풀려 수집이 멈춘 것을 알리는 데 쓴다
create table ledger_order_sources
(
    id              bigint auto_increment primary key,
    chat_id         bigint        not null comment '주인 chat id',
    source          varchar(16)   not null comment 'COUPANG | NAVERPAY',
    next_collect_at datetime(6)   null comment '다음 수집 시각 (같은 판매처를 너무 자주 방문하지 않게)',
    last_success_at datetime(6)   null comment '마지막 수집 성공 시각',
    fail_count      int           not null comment '연속 실패 횟수',
    last_error      varchar(1000) null comment '마지막 실패 사유',
    created_at      datetime(6)   not null,
    updated_at      datetime(6)   not null,
    constraint uk_ledger_order_sources unique (chat_id, source)
);
```

### 테이블에서 고른 것

- 품목 테이블은 하나다. 주문내역 품목을 따로 뒀다가 복사하지 않고 `ledger_items` 에 `order_id` 만 채워 둔다. 결제와 맞으면 `transaction_id` 를 채운다.
- 분류는 `ledger_categories` 테이블 (대분류 > 소분류, `V10`). 텔레그램 `/lg cat add · del` 로 바꾸고, LLM 에는 이 목록 안에서만 고르게 한다. 품목 · 결제에는 이름(대분류, 소분류)을 그대로 저장한다. (처음에는 코드의 enum 이었다가 식비를 세분하면서 테이블로 뺐다)
- 버튼 선택지는 테이블 없이 그 가맹점의 최근 답을 조회해서 만든다. "같은 답이면 자동 기입" 규칙은 필요해지면 테이블을 추가한다.
- 품목 금액은 없어도 된다. 분류별 합계는 품목 금액이 다 있으면 품목 기준, 아니면 결제 금액을 대표 분류에 넣는다.
- 주문과 결제는 1:1 이다. 한 주문이 여러 번 나뉘어 결제되면 맞추지 않고 질문한다.
- 같은 가맹점 · 같은 금액 · 같은 분에 두 번 결제하고 알림 내용까지 완전히 같으면 한 건으로 처리된다. 누적 금액이 찍히는 카드사는 해당 없다.

## 구현 순서

데이터가 빨리 쌓이도록 수신까지를 먼저 끝낸다.

| 단계 | 만드는 것 | 끝나면 되는 일 |
|---|---|---|
| 1. 원문 수신 ✅ | `V6__ledger_raw_messages.sql`, `LedgerIngestService`, `web` 수신 경로 · 키 필터 | 알림을 보내면 원문이 `PENDING` 으로 쌓인다 |
| 2. 파싱 ✅ | `V7__ledger_transactions.sql` (가맹점 · 결제), `NotificationParser`, 다시 처리 (api REST · MCP) | 원문이 결제가 된다 |
| 3. 폰 설정 | MacroDroid 매크로, 배터리 예외 | 실제 결제가 자동으로 쌓인다 |
| 4. 봇 질문 ✅ | `V8__ledger_questions.sql` (질문, 가맹점 `ask_policy`), 질문 발송 작업, 버튼, `TelegramSender` 가 메시지 id 반환, 글 답 원문 저장 | 결제 직후 봇이 물어보고 답이 쌓인다 |
| 5. 봇 답변 ✅ | `V9__ledger_items.sql` (품목, 결제 대표 분류, 질문 해석 상태), LLM 해석 작업, 수동 입력, 사진 답 (받자마자 읽고 사진은 저장하지 않음 — 계획의 `answer_file_id` 는 만들지 않았다) | 답하면 품목이 채워진다 |
| 6. 조회 ✅ (텔레그램) | `/lg sum` 요약 (오늘 · 이번 주 · 이번 달, 지난달 대비, 분류별), `/lg month` 결산 · 매달 1일 자동 발송. 웹 화면 web `/ledger` | 텔레그램 · 웹에서 소비 현황을 본다 |
| 7. 주문내역 (네이버페이) | `V12__ledger_orders.sql`, 주문내역 브라우저, `LedgerOrderService` (금액 · 시각 맞추기), crawler `LedgerOrderJob`. 맞춘 주문의 품목 요약을 질문의 답으로 달아 bot 해석을 다시 쓴다 | 온라인 주문 품목이 자동으로 붙는다 |

- 원문 수신(1단계)을 파서보다 먼저 배포한다. 그동안의 결제도 원문으로 남는다.
- 파서(2단계)는 실제 원문 없이 카드사 공통 요소로 먼저 만들었다. 실제 원문이 쌓이면 `FAILED` · 잘못 읽은 것을 보고 고친 뒤 다시 처리한다 ("아직 정하지 않은 것" 1번).
- 테이블은 그 테이블을 쓰는 단계에서 추가한다. 배포한 마이그레이션은 고칠 수 없으므로, 파서 · 질문 흐름을 만들면서 바뀔 수 있는 테이블을 미리 만들지 않는다. 아래 "테이블" 절은 설계안이고 번호는 `V4` 가 아니라 그때의 다음 번호를 쓴다.
- 3단계까지만 해도 결제는 빠짐없이 쌓인다. 품목은 4 ~ 5단계가 붙은 뒤 밀린 것부터 물어볼 수 있다.
- 알림 형식은 DB 템플릿이다. 맞는 템플릿이 없는 결제 알림은 원문이 `PENDING` 으로 남고, bot 이 Claude 로 초안을 만들어 "이 템플릿을 추가할까?" 묻는다 (예 → 템플릿 저장 후 다시 처리, 아니오 → `IGNORED`). 마이그레이션으로 넣은 형식의 예시는 `common` 의 `NotificationParserTest` 에 둔다 (이름 · 카드번호는 가린다). DB 를 거치는 흐름은 `web` 의 `HookTest`, 초안 · 승인 흐름은 `bot` 의 `LedgerTemplateFlowTest` 에서 본다.
- 5단계: LLM 에 결제 정보 · 답 원문 · 분류 목록을 주고 품목 목록을 정해진 형식으로 받는다. 입력이 짧아 가장 작은 모델로 충분하다. 해석에 실패하면 답 원문은 남기고 봇이 다시 묻는다.

추가되는 설정 (`.env` 에만 두고 `.env.example` 에는 빈 항목)

- `TOY_HOOK_API_KEY` — `web` 수신용 키
- LLM API 키 — `bot` 만 쓴다

## 주문내역 수집 (7단계)

수집기는 판매처마다 따로 만든다. 기존 크롤은 "페이지 하나에서 선택자로 항목 뽑기" 라 맞지 않는다. 목록을 넘기고 주문 상세까지 들어가야 하므로 브라우저 연결만 재사용한다.

### 먼저 확인할 것

판매처가 자동화 브라우저를 막을 수 있다. 수집기를 만들기 전에 확인한다.

1. ~~브라우저 컨테이너에 프로필 볼륨과 화면 보기를 붙인다~~ 했음: 크롤용과 따로 `order-browser` (README "주문내역 수집 준비"). 첫 판매처는 네이버페이
2. ~~화면으로 직접 로그인한 뒤, 자동화 세션으로 주문내역 페이지가 열리는지 본다~~ 됨 (2026-11-29): noVNC 로 로그인("로그인 상태 유지" 필수)한 뒤 새 세션에서도 로그인이 유지되고, 결제내역이 막히지 않고 열린다
3. ~~열리면 NAS 수집기, 막히면 Mac 수집기~~ → NAS 수집기

### 네이버페이에서 읽는 곳 (2026-11-29 확인)

화면 글자가 아니라 페이지가 쓰는 JSON 을 읽는다. 모두 로그인 프로필의 브라우저 안에서 GET 으로 부른다.

| 무엇 | 주소 | 내용 |
|---|---|---|
| 결제 목록 | `https://pay.naver.com/_next/data/<buildId>/pc/history.json?page=N` | `pageProps.dehydratedState.queries[].state.data.pages[].items[]`. 결제 하나에 `_id`, `serviceType`, `merchantName`, `product.name`, `date`(epoch ms), 금액(`additionalData.orderAmount` 또는 `product.price`), `orderDetailUrl` |
| buildId | 결제내역 페이지의 `window.__NEXT_DATA__.buildId` | 네이버가 배포하면 바뀌므로 매번 페이지에서 읽는다 |
| 주문 상세 (스마트스토어 · 컬리 등 `ORDER`) | `https://orders.pay.naver.com/orderApi/orderSheet/detail/?orderNo=<orderNo>` | `result.productOrders[]`: `productName`, `optionContents`, `orderQuantity`, `orderAmount`, 상태 |
| 간편결제 상세 (외부 쇼핑몰 `SIMPLE_PAYMENT`) | `https://orders.pay.naver.com/orderApi/payment/detail/info?paymentId=<payId>&yearMonthFormatDate=yyyy-MM` | 품목별 정보는 없다. "체크 파자마 세트 외 1개" 같은 대표 이름 · 수량 · 금액만 |

- `serviceType`: `ORDER`(네이버 주문, 품목 있음), `SIMPLE_PAYMENT`(외부 쇼핑몰 간편결제, 대표 이름만), `CONTENTS`(멤버십 · 콘텐츠, 예: 넷플릭스).
- 시각은 결제 목록의 `date`(분 단위까지 카드 알림과 맞출 수 있다), 주문 상세의 `payDateTime`.
- 응답에는 배송지 · 연락처 같은 개인정보도 들어 있다. 저장하는 것은 품목 이름 · 수량 · 금액 · 주문번호 · 결제 시각 · 가맹점 이름만.

어느 쪽도 안 되는 판매처는 봇 질문에 주문 화면 캡처로 답한다.

### NAS 에서 (먼저 시도)

`crawler` 가 매분 주문내역을 기다리는 결제를 보고, 있으면 그 판매처만 수집해 `LedgerOrderService` 로 바로 저장한다. `api` 앱의 API 는 필요 없다.

브라우저 컨테이너에서 바꿀 것

- 프로필 유지: 지금은 세션마다 빈 프로필로 뜬다. 프로필 폴더를 볼륨으로 붙인다. 같은 프로필은 한 번에 한 세션만 쓸 수 있으므로 수집 전용 프로필을 두고 순서대로 돌린다.
- 화면 보기: `SE_START_VNC` 를 켜고 7900 포트(noVNC)를 NAS 내부망 주소에만 연다. 기본 비밀번호가 공개돼 있으니 `SE_VNC_PASSWORD` 로 바꾼다.
- 로그인용 세션: 컨테이너는 요청이 올 때만 Chrome 을 띄운다. 저장 프로필로 로그인 페이지를 열고 몇 분 유지하는 기능이 필요하다 (예: `/lg login coupang`). 유휴 세션 정리(`SE_NODE_SESSION_TIMEOUT: 300`)에 닫히지 않게 살려 둔다.
- 화면의 한글이 깨지면 글꼴을 추가한다.

7900 포트에 닿으면 로그인된 쇼핑 계정의 브라우저를 그대로 조작할 수 있다. 포트포워딩 · 리버스 프록시에 연결하지 않는다. 비밀번호는 어디에도 저장하지 않는다.

### Mac 에서 (NAS 가 막힐 때)

서버가 Mac 을 부르지 않는다. Mac 이 스스로 실행해서 서버에 묻는다.

1. launchd 로 하루 한 번 실행 (잠들어 있었으면 깨어날 때 실행)
2. `api` 에 닿지 않으면 (집 밖이면) 끝
3. 주문내역을 기다리는 결제가 있는지 `api` 에 묻는다. 없으면 브라우저를 열지 않고 끝
4. 수집 전용 브라우저 프로필로 그 판매처의 주문내역을 읽는다
5. `api` 로 보낸다. 로그인이 풀렸으면 실패를 보고하고 서버가 봇으로 알린다

`api` 에 매칭 대기 목록 조회 · 주문내역 수신 API 두 개가 필요하다. Mac 이 집에 없는 동안은 품목이 붙지 않고, 재시도가 끝나면 봇 질문으로 넘어간다.

### 공통

- 수집이 연속으로 실패하면 기존 알림 큐로 알린다 ("쿠팡 로그인이 풀렸다옹").
- 포인트를 섞어 써서 금액이 안 맞거나 한 주문이 나뉘어 결제되면 못 맞춘다. 질문으로 넘어간다.

## 아직 정하지 않은 것

1. 알림 형식 (2단계 전): 카드사와 알림 경로(문자 · 앱 푸시 · 알림톡), 실제 알림 원문. 파서는 이게 있어야 만든다. 원문을 저장소에 넣을 때는 이름 · 카드번호를 가린다.
2. ~~분류 목록~~ 정함 (2026-11-30 정리, V13): 대분류 15개 — 식비 · 주거/통신 · 보험 · 생활용품 · 패션/미용 · 건강 · 교육 · 육아 · 교통/차량 · 문화생활 · 여행 · 경조사/모임 · 용돈 · 구독 · 기타. 이후는 `/lg cat` 으로 바꾼다
3. 수집할 판매처 (7단계 전): 한두 달 써 보고 질문이 많은 곳부터 정한다
4. 놓친 알림 보완: `web` 이 내려가 있거나 폰이 오프라인일 때의 알림은 유실된다. 카드 명세서로 대조하는 기능을 나중에 붙인다
