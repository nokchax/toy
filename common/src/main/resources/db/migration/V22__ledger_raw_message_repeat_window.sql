-- 같은 글자의 알림도 시간이 지나 다시 오면 새 원문이다 (날짜 없는 삼성페이 알림은 같은 가게 · 같은 금액이면 글자가 매번 같다).
-- 중복은 받은 시각이 10분 안인 같은 알림만 본다. 앱이 먼저 시간 창으로 찾고, 동시에 들어온 요청은 이 unique 가 막는다.
alter table ledger_raw_messages
    add column received_slot bigint null comment 'received_at 을 10분 단위로 자른 번호 (epoch 초 / 600). V22 이전 원문은 null';

alter table ledger_raw_messages drop index uk_ledger_raw_messages_hash;

alter table ledger_raw_messages
    add constraint uk_ledger_raw_messages_hash_slot unique (chat_id, body_hash, received_slot);
