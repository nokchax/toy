-- 봇과 주고받은 최근 대화. 일반 글을 Claude 가 처리 방법을 고를 때 "방금 것", "아까 그거" 를 알 수 있게 넘긴다
-- 오래된 것은 bot 이 지운다 (14일). 사진은 저장하지 않는다 (설명 글만)

create table ledger_chat_messages
(
    id                  bigint auto_increment primary key,
    chat_id             bigint        not null,
    direction           varchar(8)    not null comment 'IN 사람 → 봇 | OUT 봇 → 사람',
    telegram_message_id int           null comment '텔레그램 메시지 id (고친 메시지면 그 메시지)',
    reply_to_message_id int           null comment '사람이 답장한 메시지 id',
    text                varchar(1000) not null comment '글 (앞 1000자). 버튼은 "(버튼) /lg del 7"',
    transaction_id      bigint        null comment '관련 결제 (알 수 있을 때만)',
    created_at          datetime(6)   not null,
    updated_at          datetime(6)   not null
);

create index ix_ledger_chat_messages_chat on ledger_chat_messages (chat_id, id);
create index ix_ledger_chat_messages_created_at on ledger_chat_messages (created_at);
