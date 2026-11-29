-- 가계부 4단계: 결제마다 봇이 무엇을 샀는지 묻는다 (docs/ledger-plan.md)
-- 답 해석(LLM) · 사진 답 · 품목 테이블은 5단계에서 추가한다

-- 가맹점마다 물을지. NEVER 면 묻지 않는다 (교통 · 구독 등)
alter table ledger_merchants
    add column ask_policy varchar(16) not null default 'ASK' comment 'ASK | NEVER';

-- 봇이 물어볼 질문. 발송 큐 역할도 한다
create table ledger_questions
(
    id                  bigint auto_increment primary key,
    chat_id             bigint        not null comment '물어볼 chat id',
    transaction_id      bigint        not null comment '결제 id',
    status              varchar(16)   not null comment 'WAITING 보낼 차례 | ASKED | ANSWERED | SKIPPED | CANCELED',
    ask_at              datetime(6)   not null comment '물어볼 시각 (보내기 실패하면 뒤로 민다)',
    asked_at            datetime(6)   null comment '물어본 시각',
    telegram_message_id int           null comment '질문 메시지 id. 답장을 이 질문에 잇는다',
    answer_text         varchar(1000) null comment '받은 답 원문',
    answered_at         datetime(6)   null comment '답한 시각',
    created_at          datetime(6)   not null,
    updated_at          datetime(6)   not null,
    constraint uk_ledger_questions_transaction unique (transaction_id)
);

create index idx_ledger_questions_due on ledger_questions (status, ask_at);
create index idx_ledger_questions_message on ledger_questions (chat_id, telegram_message_id);
