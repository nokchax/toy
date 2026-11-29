-- 가계부 분류를 코드의 enum 에서 테이블로 옮긴다: 대분류 > 소분류, 텔레그램 /lg cat 으로 추가 · 삭제
-- 기본 분류는 처음 쓸 때 앱이 채운다 (chat id 를 SQL 이 모르므로)

create table ledger_categories
(
    id         bigint auto_increment primary key,
    chat_id    bigint      not null comment '주인 chat id',
    major      varchar(32) not null comment '대분류',
    minor      varchar(32) not null comment '소분류. 빈 문자열이면 대분류 자체',
    sort_order int         not null comment '보여 줄 순서',
    created_at datetime(6) not null,
    updated_at datetime(6) not null,
    constraint uk_ledger_categories unique (chat_id, major, minor)
);

-- 품목 · 결제의 분류를 enum 이름 하나에서 (대분류, 소분류) 로 바꾼다
alter table ledger_items
    add column category_major varchar(32) not null default '기타' comment '대분류';
alter table ledger_items
    add column category_minor varchar(32) null comment '소분류 (없으면 null)';

update ledger_items
set category_major = case category
                         when 'FOOD' then '식비'
                         when 'CAFE' then '식비'
                         when 'GROCERY' then '식비'
                         when 'TRANSPORT' then '교통'
                         when 'SHOPPING' then '쇼핑'
                         when 'SUBSCRIPTION' then '구독'
                         when 'HOUSING' then '주거/통신'
                         when 'MEDICAL' then '의료'
                         when 'LEISURE' then '문화/여가'
                         else '기타' end,
    category_minor = case category
                         when 'CAFE' then '간식/카페'
                         when 'GROCERY' then '식재료'
                         else null end;

alter table ledger_items drop column category;

alter table ledger_transactions
    add column category_major varchar(32) null comment '대표 대분류 (금액이 가장 큰 품목)';
alter table ledger_transactions
    add column category_minor varchar(32) null comment '대표 소분류';

update ledger_transactions
set category_major = case category
                         when 'FOOD' then '식비'
                         when 'CAFE' then '식비'
                         when 'GROCERY' then '식비'
                         when 'TRANSPORT' then '교통'
                         when 'SHOPPING' then '쇼핑'
                         when 'SUBSCRIPTION' then '구독'
                         when 'HOUSING' then '주거/통신'
                         when 'MEDICAL' then '의료'
                         when 'LEISURE' then '문화/여가'
                         when 'ETC' then '기타'
                         else null end,
    category_minor = case category
                         when 'CAFE' then '간식/카페'
                         when 'GROCERY' then '식재료'
                         else null end;

alter table ledger_transactions drop column category;

-- 이미 해석한 답을 새 분류(소분류 포함)로 다시 해석하게 한다 (bot 이 다음 주기에 처리)
update ledger_questions
set interpreted_at     = null,
    interpret_attempts = 0,
    interpret_error    = null
where status = 'ANSWERED';
