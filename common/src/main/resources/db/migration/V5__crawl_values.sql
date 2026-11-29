-- 값 추이 (가격 등). track_value 를 켠 크롤만 실행할 때마다 필터를 통과한 첫 항목의 숫자를 남긴다
alter table crawls
    add column track_value varchar(5) not null default 'FALSE' comment '값 추이 저장 여부 TRUE | FALSE';
alter table crawls
    add constraint ck_crawls_track_value check (track_value in ('TRUE', 'FALSE'));

create table crawl_values
(
    id          bigint auto_increment primary key,
    crawl_id    bigint         not null comment '크롤 id',
    observed_at datetime(6)    not null comment '값을 읽은 시각',
    num_value   decimal(18, 2) null comment '항목 글자에서 읽은 숫자. 숫자가 없으면 null (품절 등)',
    raw_text    varchar(1024)  not null comment '항목 글자 원문',
    created_at  datetime(6)    not null,
    updated_at  datetime(6)    not null
);

create index idx_crawl_values_crawl on crawl_values (crawl_id, observed_at);
