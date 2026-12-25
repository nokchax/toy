-- 할 일: 날짜 없이 적어 두고, 다 하면 목록에서 없앤다 (TodoService)
-- 완료해도 줄은 지우지 않고 done_at 만 남긴다: 버튼을 잘못 눌렀을 때 되돌리려고
create table todos
(
    id         bigint auto_increment primary key,
    chat_id    bigint       not null,
    content    varchar(100) not null,
    done_at    datetime(6)  null comment '완료한 시각. null = 아직 할 일 (목록에 보인다)',
    created_at datetime(6)  not null,
    updated_at datetime(6)  not null
);

create index ix_todos_chat_done on todos (chat_id, done_at);
