-- 가맹점별 분류 기억: 같은 가게의 다음 결제는 처음부터 지난 분류로 넣는다 (LedgerIngestService)
-- 처음 보는 가게의 결제를 건너뛰면 bot 이 가게 이름으로 분류를 추정해 여기에 채운다 (LedgerCategoryGuessJob)

alter table ledger_merchants
    add column category_major varchar(32) null comment '이 가게의 분류 (마지막으로 정한 대분류)';
alter table ledger_merchants
    add column category_minor varchar(32) null comment '소분류';
alter table ledger_merchants
    add column category_guessed_at datetime(6) null comment '가게 이름으로 분류를 추정한 시각 (한 번만 추정한다)';

-- 이미 분류된 결제가 있으면 가장 최근 결제의 분류로 채운다
update ledger_merchants m
set category_major = (select t.category_major
                      from ledger_transactions t
                      where t.merchant_id = m.id and t.category_major is not null
                      order by t.paid_at desc, t.id desc
                      limit 1),
    category_minor = (select t.category_minor
                      from ledger_transactions t
                      where t.merchant_id = m.id and t.category_major is not null
                      order by t.paid_at desc, t.id desc
                      limit 1);
