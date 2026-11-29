-- 가계부 5단계: 질문에 한 답(또는 수동 입력)을 LLM 으로 품목 · 분류로 바꾼다 (docs/ledger-plan.md)

-- 품목. 답 · 수동 입력 어디서 왔든 여기 모인다 (주문내역 품목은 7단계에서 order_id 를 추가한다)
create table ledger_items
(
    id             bigint auto_increment primary key,
    transaction_id bigint         not null comment '결제 id',
    name           varchar(255)   not null comment '품목 이름',
    quantity       int            not null comment '수량',
    amount         decimal(15, 2) null comment '이 품목에 쓴 금액 (모르면 null)',
    category       varchar(32)    not null comment '분류 (LedgerCategory)',
    memo           varchar(255)   null comment '메모 (동료 것, 선물 등)',
    source         varchar(16)    not null comment 'ANSWER | MANUAL',
    created_at     datetime(6)    not null,
    updated_at     datetime(6)    not null
);

create index idx_ledger_items_transaction on ledger_items (transaction_id);

-- 결제의 대표 분류 (금액이 가장 큰 품목의 분류)
alter table ledger_transactions
    add column category varchar(32) null comment '대표 분류 (LedgerCategory)';

-- 답 해석 상태. 해석은 bot 이 한다 (LLM 호출은 bot 에서만)
alter table ledger_questions
    add column interpreted_at datetime(6) null comment '답을 품목으로 바꾼 시각';
alter table ledger_questions
    add column interpret_attempts int not null default 0 comment '해석 시도 횟수';
alter table ledger_questions
    add column interpret_error varchar(1000) null comment '마지막 해석 실패 사유';

create index idx_ledger_questions_interpret on ledger_questions (status, interpreted_at);
