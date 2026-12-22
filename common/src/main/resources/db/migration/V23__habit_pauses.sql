-- 습관을 쉬는 기간. 기간 안의 날은 해야 하는 날로 치지 않는다 (알림 · 못한 날 · 달성률 분모에서 빠진다)
-- 쉬기 → 다시 하기를 여러 번 할 수 있어 기간마다 한 줄. 습관마다 열린 기간(resumed_on null)은 하나뿐이고 기간끼리 겹치지 않는다 (HabitService)
create table habit_pauses
(
    id         bigint auto_increment primary key,
    habit_id   bigint      not null,
    paused_on  date        not null comment '이 날부터 쉰다',
    resumed_on date        null comment '이 날부터 다시 한다 (이 날은 쉬지 않는다). null = 쉬는 중',
    created_at datetime(6) not null,
    updated_at datetime(6) not null
);

create index ix_habit_pauses_habit on habit_pauses (habit_id, paused_on);
