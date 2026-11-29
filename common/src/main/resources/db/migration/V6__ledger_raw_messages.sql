-- 가계부: 받은 결제 알림 원문. 카드사 알림 형식이 제각각이라, 파서를 고친 뒤 다시 돌릴 수 있게 그대로 둔다
-- 나머지 가계부 테이블은 그 테이블을 쓰는 코드와 함께 추가한다 (docs/ledger-plan.md)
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

create index idx_ledger_raw_messages_status on ledger_raw_messages (parse_status, id);
