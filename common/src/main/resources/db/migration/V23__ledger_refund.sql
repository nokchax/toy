-- 환급(교통비 환급금 등)을 취소와 구분한다. 환급도 금액은 음수로 넣어 그 분류 · 그 달 합계에서 빠진다
-- 이미 있는 음수 결제(원거래를 못 찾은 취소)는 환급이 아니라 FALSE 그대로다
alter table ledger_transactions
    add column refund varchar(5) not null default 'FALSE' comment '환급인지 TRUE | FALSE';
alter table ledger_transactions
    add constraint ck_ledger_transactions_refund check (refund in ('TRUE', 'FALSE'));
