-- 가계부 7단계: 주문내역 (네이버페이). 카드 결제와 금액 · 시각으로 맞추면 그 주문의 품목을 답으로 단다

create table ledger_orders
(
    id             bigint auto_increment primary key,
    chat_id        bigint         not null comment '주인 chat id',
    source         varchar(16)    not null comment '주문내역 출처 (NAVERPAY)',
    external_id    varchar(64)    not null comment '출처의 결제 · 주문 id',
    merchant_name  varchar(255)   not null comment '판매처 이름',
    summary        varchar(1000)  not null comment '품목 요약 (질문의 답으로 단 글)',
    amount         decimal(15, 2) not null comment '결제 금액 (원)',
    paid_at        datetime(6)    not null comment '출처가 알려 준 결제 시각',
    transaction_id bigint         not null comment '맞춘 결제 id',
    created_at     datetime(6)    not null,
    updated_at     datetime(6)    not null,
    constraint uk_ledger_orders_external unique (chat_id, source, external_id),
    constraint uk_ledger_orders_transaction unique (transaction_id)
);

-- 결제마다 주문내역을 몇 번 찾아봤는지 · 다음에 찾을 시각 (null 이면 더 찾지 않는다)
alter table ledger_transactions
    add column order_lookup_attempts int not null default 0 comment '주문내역을 찾아본 횟수';
alter table ledger_transactions
    add column order_lookup_at datetime(6) null comment '다음에 주문내역을 찾을 시각. null 이면 찾지 않음';
