-- 가계부 2단계: 알림 원문을 파싱해서 만드는 가맹점 · 결제 (docs/ledger-plan.md)
-- 질문 정책 · 분류 · 품목 상태 같은 컬럼은 그걸 쓰는 단계에서 추가한다

-- 가맹점. 알림에 처음 찍힐 때 자동으로 생긴다
create table ledger_merchants
(
    id           bigint auto_increment primary key,
    chat_id      bigint       not null comment '주인 chat id',
    raw_name     varchar(128) not null comment '알림에 찍힌 가맹점명',
    display_name varchar(64)  not null comment '묶어 볼 이름 (지금은 raw_name 과 같다)',
    created_at   datetime(6)  not null,
    updated_at   datetime(6)  not null,
    constraint uk_ledger_merchants_name unique (chat_id, raw_name)
);

-- 결제 한 건
create table ledger_transactions
(
    id                 bigint auto_increment primary key,
    chat_id            bigint         not null comment '주인 chat id',
    raw_message_id     bigint         null comment '원문 id (수동 입력이면 null). 원문 하나에 결제 하나',
    merchant_id        bigint         null comment '가맹점 id',
    source             varchar(16)    not null comment 'NOTIFICATION | MANUAL',
    paid_at            datetime(6)    not null comment '결제 시각 (알림에 없으면 받은 시각)',
    amount             decimal(15, 2) not null comment '결제 금액. 원거래를 못 찾은 취소는 음수',
    currency           varchar(3)     not null comment 'KRW, USD 등',
    payment_method     varchar(32)    null comment '카드 이름 · 끝자리, 간편결제 이름',
    installment_months int            not null comment '할부 개월 (일시불 0)',
    canceled_at        datetime(6)    null comment '취소 시각 (취소 알림이 원거래를 찾은 경우)',
    created_at         datetime(6)    not null,
    updated_at         datetime(6)    not null,
    constraint uk_ledger_transactions_raw unique (raw_message_id)
);

create index idx_ledger_transactions_paid on ledger_transactions (chat_id, paid_at);
create index idx_ledger_transactions_merchant on ledger_transactions (merchant_id, paid_at);
