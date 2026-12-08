-- 시드 템플릿이 {*} 로 버리던 누적금액을 {cumulative} 로 읽는다. 같은 분 · 같은 금액 결제를 누적금액으로 구별한다 (SamePaymentFinder)
-- 사람이 고친 템플릿은 건드리지 않도록 시드 그대로인 것만 바꾼다
update ledger_notification_templates
set pattern    = '{*}신한({card})해외승인 {*} {amount} {currency} ({*}){datetime} {merchant} 누적{cumulative}',
    updated_at = now(6)
where name = '신한카드 해외승인 문자'
  and pattern = '{*}신한({card})해외승인 {*} {amount} {currency} ({*}){datetime} {merchant} 누적{*}';

update ledger_notification_templates
set pattern    = '{*}[{paymentMethod}승인] {*}- 승인금액: {amount}원({installments}) - 승인일시: {datetime} - 가맹점명: {merchant} - 누적금액: {cumulative}',
    updated_at = now(6)
where name = '신한카드 앱 승인'
  and pattern = '{*}[{paymentMethod}승인] {*}- 승인금액: {amount}원({installments}) - 승인일시: {datetime} - 가맹점명: {merchant} - 누적금액: {*}';

update ledger_notification_templates
set pattern    = '{*}{paymentMethod}승인 {*} {amount}원{*}{datetime} {merchant} 누적{cumulative}',
    updated_at = now(6)
where name = '신한카드 승인 문자 (누적)'
  and pattern = '{*}{paymentMethod}승인 {*} {amount}원{*}{datetime} {merchant} 누적{*}';
