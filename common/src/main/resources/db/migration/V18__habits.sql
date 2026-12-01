-- 습관: 정한 요일 · 시각에 알림을 보내고, 했는지(완료 · 쉼)를 날짜마다 남긴다 (HabitService)
-- 못한 날은 저장하지 않는다: 해야 하는 날이 지났는데 완료 · 쉼이 없으면 못한 것으로 계산한다

create table habits
(
    id                    bigint auto_increment primary key,
    chat_id               bigint      not null,
    name                  varchar(32) not null comment '습관 이름 (채팅 안에서 유일)',
    remind_before_minutes int         null comment '몇 분 전에 알릴지 (0 = 제시간, null = 알리지 않음)',
    starts_on             date        not null comment '이 날부터 센다 (그 전은 못한 날로 치지 않는다)',
    created_at            datetime(6) not null,
    updated_at            datetime(6) not null
);

create unique index uk_habits_chat_name on habits (chat_id, name);

-- 요일별 시각. 요일을 고르지 않으면 7개 요일 모두 (매일)
-- 지금은 요일마다 시각 하나 (하루 여러 번은 습관을 나눠 등록). 늘리려면 unique 를 (habit_id, day_of_week, time_of_day) 로 바꾼다
create table habit_schedules
(
    id          bigint auto_increment primary key,
    habit_id    bigint      not null,
    day_of_week int         not null comment '1 = 월요일 ... 7 = 일요일 (ISO)',
    time_of_day time        not null comment '할 시각 (한국 시간)',
    created_at  datetime(6) not null,
    updated_at  datetime(6) not null
);

create unique index uk_habit_schedules on habit_schedules (habit_id, day_of_week);

-- 해야 하는 날 하나의 기록. 알림을 보내거나 완료 · 쉼 · 코멘트를 남길 때 생긴다
create table habit_checks
(
    id                  bigint auto_increment primary key,
    habit_id            bigint        not null,
    due_on              date          not null comment '해야 하는 날',
    status              varchar(16)   not null comment 'PENDING (알림만 감) | DONE | SKIPPED',
    done_at             datetime(6)   null comment '완료 · 쉼을 누른 시각',
    done_on             date          null comment '실제로 한 날. 해야 하는 날과 다르면 그 주 안에 채운 것',
    comment             varchar(500)  null,
    reminded_at         datetime(6)   null comment '알림을 보낸 시각',
    reminder_message_id int           null comment '알림 텔레그램 메시지 id (답장으로 코멘트)',
    created_at          datetime(6)   not null,
    updated_at          datetime(6)   not null
);

create unique index uk_habit_checks on habit_checks (habit_id, due_on);
create index ix_habit_checks_message on habit_checks (reminder_message_id);

-- 저녁 정리 알림을 보낸 날 (하루 한 번, 다시 떠도 또 보내지 않게)
create table habit_recaps
(
    id         bigint auto_increment primary key,
    chat_id    bigint      not null,
    recap_on   date        not null,
    created_at datetime(6) not null,
    updated_at datetime(6) not null
);

create unique index uk_habit_recaps on habit_recaps (chat_id, recap_on);
