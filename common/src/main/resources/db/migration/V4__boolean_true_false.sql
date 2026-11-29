-- 불린 컬럼을 'TRUE' / 'FALSE' 문자열로 바꾼다 (BooleanTextConverter)
-- MySQL 의 boolean 은 tinyint(1) 이라 1 / 0 으로 저장된다
alter table crawls
    add column active_text varchar(5) not null default 'FALSE' comment '실행 여부 TRUE | FALSE';

update crawls
set active_text = case when active then 'TRUE' else 'FALSE' end;

alter table crawls drop index idx_crawls_due;
alter table crawls drop column active;
alter table crawls rename column active_text to active;
alter table crawls
    add constraint ck_crawls_active check (active in ('TRUE', 'FALSE'));

create index idx_crawls_due on crawls (active, next_run_at);
