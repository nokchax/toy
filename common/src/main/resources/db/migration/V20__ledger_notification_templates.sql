-- 알림 필터: 템플릿을 맞춰 보기 전에 거른다. 모든 필터를 통과해야(AND) 템플릿으로 넘어가고, 하나라도 걸리면 원문은 IGNORED (NotificationFilter)
-- type: SENDER (보낸 앱이 목록에 있어야 통과) | SENDER_EXCLUDE (보낸 앱이 목록에 있으면 걸림)
-- 보낸 앱이 없는 원문(직접 넣은 알림)은 보낸 앱 필터를 통과한다
create table ledger_notification_filters
(
    id            bigint auto_increment primary key,
    type          varchar(16)   not null comment 'SENDER | SENDER_EXCLUDE',
    filter_values varchar(2000) not null comment '값 목록, 한 줄에 하나 (보낸 앱 패키지 이름 등)',
    created_at    datetime(6)   not null,
    updated_at    datetime(6)   not null
);

-- 알림 템플릿: 알림 형식("₩{amount} 결제 완료\n{merchant}")과 읽는 규칙을 DB 에 둔다 (NotificationTemplate · NotificationParser)
-- 위에서부터(id 순) 맞춰 보고 처음 맞은 템플릿으로 읽는다. 구체적인 형식이 먼저 와야 한다
-- 맞는 템플릿이 없는 결제 같은 알림은 원문이 PENDING 으로 남고, bot 이 Claude 로 초안을 만들어 사람에게 묻는다 (ledger_template_proposals)
create table ledger_notification_templates
(
    id             bigint auto_increment primary key,
    name           varchar(64)   not null comment '사람이 보는 이름 (예: 하나카드 체크승인 문자)',
    pattern        varchar(1000) not null comment '알림 형식. {amount} {merchant} {paymentMethod} {installments} {datetime} {currency} {이름} {*}',
    field_mappings varchar(1000) null comment '고정값 · 조합 (한 줄에 key=value. 예: paymentMethod=하나카드({card}), kind=CANCEL, withdrawal=true)',
    is_payment     varchar(5)    not null comment '결제 알림인지 TRUE | FALSE (FALSE 면 맞은 알림을 IGNORED 로)',
    created_at     datetime(6)   not null,
    updated_at     datetime(6)   not null,
    constraint ck_ledger_notification_templates_is_payment check (is_payment in ('TRUE', 'FALSE'))
);

-- 새 형식 알림의 템플릿 초안 (Claude 가 만듦). 사람이 승인하면 템플릿이 되고 원문을 다시 처리한다. 원문 하나에 초안 하나
create table ledger_template_proposals
(
    id                  bigint auto_increment primary key,
    chat_id             bigint        not null,
    raw_message_id      bigint        not null comment '초안을 만든 원문',
    status              varchar(16)   not null comment 'DRAFTED (보내기 전) | ASKED | APPROVED | REJECTED | FAILED (초안이 원문과 안 맞음) | CLOSED (다른 템플릿으로 처리됨)',
    name                varchar(64)   null,
    pattern             varchar(1000) null,
    field_mappings      varchar(1000) null,
    is_payment          varchar(5)    not null default 'TRUE' comment 'TRUE | FALSE',
    error               varchar(1000) null comment '초안이 안 맞은 이유',
    telegram_message_id int           null comment '물어본 메시지',
    template_id         bigint        null comment '승인해서 만든 템플릿',
    created_at          datetime(6)   not null,
    updated_at          datetime(6)   not null,
    constraint uk_ledger_template_proposals_raw unique (raw_message_id),
    constraint ck_ledger_template_proposals_is_payment check (is_payment in ('TRUE', 'FALSE'))
);

create index idx_ledger_template_proposals_status on ledger_template_proposals (status, id);

-- 결제 알림을 보내지 않는 메신저 · 협업 앱 (코드에 있던 목록을 옮김). 대화 · 공지에 "법인카드", "승인" 이 섞여 결제로 읽히는 것을 막는다
-- 카카오톡은 넣지 않는다 (카드사 알림톡이 카카오톡으로 온다)
insert into ledger_notification_filters (type, filter_values, created_at, updated_at)
values ('SENDER_EXCLUDE', concat_ws(char(10), 'com.Slack', 'org.telegram.messenger', 'com.discord', 'jp.naver.line.android', 'com.microsoft.teams',
                                    'com.whatsapp', 'com.facebook.orca', 'com.google.android.apps.dynamite'), now(6), now(6));

-- 지금까지 받은 알림 형식 (이름 · 카드 끝자리 같은 값은 {*} · 변수로 둔다)
insert into ledger_notification_templates (name, pattern, field_mappings, is_payment, created_at, updated_at)
values ('신한카드 해외승인 문자', '{*}신한({card})해외승인 {*} {amount} {currency} ({*}){datetime} {merchant} 누적{*}', 'paymentMethod=신한카드({card})', 'TRUE', now(6), now(6)),
       ('하나카드 체크승인 문자', '{*}하나{card}체크승인 {*} {amount}원{*}{datetime} {merchant}', 'paymentMethod=하나카드({card})', 'TRUE', now(6), now(6)),
       ('신한카드 앱 승인', '{*}[{paymentMethod}승인] {*}- 승인금액: {amount}원({installments}) - 승인일시: {datetime} - 가맹점명: {merchant} - 누적금액: {*}', null, 'TRUE', now(6), now(6)),
       ('신한카드 승인취소 문자 (누적)', '{*}{paymentMethod}승인취소 {*} {amount}원{*}{datetime} {merchant} 누적{*}', 'kind=CANCEL', 'TRUE', now(6), now(6)),
       ('신한카드 승인취소 문자', '{*}{paymentMethod}승인취소 {*} {amount}원{*}{datetime} {merchant}', 'kind=CANCEL', 'TRUE', now(6), now(6)),
       ('신한카드 승인 문자 (누적)', '{*}{paymentMethod}승인 {*} {amount}원{*}{datetime} {merchant} 누적{*}', null, 'TRUE', now(6), now(6)),
       ('신한카드 승인 문자', '{*}{paymentMethod}승인 {*} {amount}원{*}{datetime} {merchant}', null, 'TRUE', now(6), now(6)),
       ('토스 결제 완료', '{amount}원 결제 완료 {paymentMethod} ・ {merchant}({installments}){*}', null, 'TRUE', now(6), now(6)),
       ('삼성페이 결제 완료', '₩{amount} 결제 완료 {merchant}', null, 'TRUE', now(6), now(6)),
       ('신한 SOL 출금', '출금 {amount}원 {merchant} {paymentMethod} {datetime}', 'withdrawal=true', 'TRUE', now(6), now(6)),
       ('전자결재 알림', '{*}전자결재{*}', null, 'FALSE', now(6), now(6));
