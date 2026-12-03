-- 은행 출금 알림을 결제로 넣을 상대 (전세대출 이자 계좌, 월세 받는 사람 등). 출금 알림의 받는 쪽이 가맹점 이름(raw_name)이다
-- 정하지 않은 상대의 출금(이체 등)은 지금처럼 원문만 남긴다 (LedgerIngestService)

alter table ledger_merchants
    add column record_withdrawals varchar(5) not null default 'FALSE' comment '이 상대로 나간 출금을 결제로 넣을지 TRUE | FALSE';
alter table ledger_merchants
    add constraint ck_ledger_merchants_record_withdrawals check (record_withdrawals in ('TRUE', 'FALSE'));
