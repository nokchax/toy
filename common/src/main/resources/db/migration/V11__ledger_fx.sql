-- 가계부: 외화 결제를 원화로 환산한다 (결제일 기준 환율, bot 이 채운다)

-- 날짜별 환율 (같은 날짜는 다시 묻지 않는다)
create table ledger_fx_rates
(
    id         bigint auto_increment primary key,
    currency   varchar(3)     not null comment '외화 (USD 등)',
    rate_date  date           not null comment '요청한 날짜 (결제일)',
    source_date date          not null comment '환율이 고시된 날짜 (주말이면 직전 영업일)',
    rate       decimal(18, 6) not null comment '외화 1 단위 = 원',
    created_at datetime(6)    not null,
    updated_at datetime(6)    not null,
    constraint uk_ledger_fx_rates unique (currency, rate_date)
);

alter table ledger_transactions
    add column amount_krw decimal(15, 2) null comment '원화 금액. 외화면 환산 금액 (아직이면 null)';
alter table ledger_transactions
    add column fx_rate decimal(18, 6) null comment '환산에 쓴 환율 (수수료 포함). 원화 결제면 null';

update ledger_transactions
set amount_krw = amount
where currency = 'KRW';
