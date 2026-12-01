-- 가계부 태그: 여행처럼 분류와 상관없이 결제를 묶어 본다 ("공주여행")
-- 기간을 주면 그 기간 결제에 붙이고, 나중에 들어오는 결제에도 붙인다 (LedgerTagService)

create table ledger_tags
(
    id         bigint auto_increment primary key,
    chat_id    bigint      not null,
    name       varchar(32) not null comment '태그 이름 (띄어쓰기 없음)',
    starts_on  date        null comment '자동으로 붙일 기간 시작일 (없으면 직접 붙인 결제만)',
    ends_on    date        null comment '자동으로 붙일 기간 마지막 날 (포함)',
    created_at datetime(6) not null,
    updated_at datetime(6) not null
);

create unique index uk_ledger_tags_chat_name on ledger_tags (chat_id, name);

-- 결제 ↔ 태그. 결제 하나에 태그 여러 개
create table ledger_transaction_tags
(
    id             bigint auto_increment primary key,
    transaction_id bigint      not null,
    tag_id         bigint      not null,
    created_at     datetime(6) not null,
    updated_at     datetime(6) not null
);

create unique index uk_ledger_transaction_tags on ledger_transaction_tags (tag_id, transaction_id);
create index ix_ledger_transaction_tags_transaction on ledger_transaction_tags (transaction_id);
