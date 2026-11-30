-- 외부 API (Claude 등) 요청 · 응답 기록. 프롬프트를 고치거나 비용 · 실패를 볼 때 쓴다
-- 사진은 base64 를 빼고 길이만 남긴다. API 키 같은 헤더는 저장하지 않는다 (본문만)

create table api_call_logs
(
    id                          bigint auto_increment primary key,
    provider                    varchar(32)   not null comment 'API 제공자 (ANTHROPIC)',
    operation                   varchar(64)   not null comment '무슨 일로 불렀는지 (ledger.answer 등)',
    model                       varchar(64)   null comment '모델 id',
    status                      varchar(16)   not null comment 'SUCCESS | FAILED',
    http_status                 int           null comment '실패했을 때 HTTP 상태 (연결 오류면 null)',
    request_body                longtext      not null comment '요청 본문 JSON',
    response_body               longtext      null comment '응답 본문 JSON (실패면 오류 본문)',
    error                       varchar(1000) null comment '실패 이유',
    input_tokens                bigint        null,
    output_tokens               bigint        null,
    cache_read_input_tokens     bigint        null,
    cache_creation_input_tokens bigint        null,
    duration_ms                 bigint        not null comment '걸린 시간',
    created_at                  datetime(6)   not null,
    updated_at                  datetime(6)   not null
);

create index ix_api_call_logs_created_at on api_call_logs (created_at);
