-- 직전 결과를 자르지 않고 모두 담는다. 4000자에서 잘리면 뒤쪽 항목이 다음 비교에서 "추가"로 나왔다
alter table crawls
    modify column last_snapshot longtext null comment '직전 결과 텍스트 (CHANGED 모드에서 이전 값 표시용, 줄 단위)';
