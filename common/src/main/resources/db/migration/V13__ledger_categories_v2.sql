-- 가계부 분류 정리: 대분류 15개 (LedgerCategoryService.DEFAULTS 와 같은 목록)
-- 1) 기존 결제 · 품목을 새 분류로 옮긴다: 교통 → 교통/차량, 의료 → 건강, 문화/여가 → 문화생활, 쇼핑 → 기타
-- 2) 채팅마다 분류 목록을 새로 만든다. "기타" 는 지울 수 없어 채팅마다 하나씩 있으므로 그 줄로 채팅을 찾는다

update ledger_items
set category_major = case category_major
                         when '교통' then '교통/차량'
                         when '의료' then '건강'
                         when '문화/여가' then '문화생활'
                         else '기타' end,
    category_minor = null
where category_major in ('교통', '의료', '문화/여가', '쇼핑');

update ledger_transactions
set category_major = case category_major
                         when '교통' then '교통/차량'
                         when '의료' then '건강'
                         when '문화/여가' then '문화생활'
                         else '기타' end,
    category_minor = null
where category_major in ('교통', '의료', '문화/여가', '쇼핑');

delete
from ledger_categories
where not (major = '기타' and minor = '');

insert into ledger_categories (chat_id, major, minor, sort_order, created_at, updated_at)
select c.chat_id, v.major, v.minor, v.sort_order, now(6), now(6)
from (select distinct chat_id from ledger_categories) c
         cross join (select '식비' as major, '' as minor, 1 as sort_order
                     union all select '식비', '외식', 2
                     union all select '식비', '배달', 3
                     union all select '식비', '데이트', 4
                     union all select '식비', '식재료', 5
                     union all select '식비', '간식/카페', 6
                     union all select '식비', '술/회식', 7
                     union all select '식비', '기타', 8
                     union all select '주거/통신', '', 9
                     union all select '주거/통신', '월세', 10
                     union all select '주거/통신', '관리비', 11
                     union all select '주거/통신', '공과금', 12
                     union all select '주거/통신', '통신비', 13
                     union all select '주거/통신', '전세대출 이자', 14
                     union all select '보험', '', 15
                     union all select '생활용품', '', 16
                     union all select '생활용품', '가구/가전', 17
                     union all select '생활용품', '주방/욕실', 18
                     union all select '생활용품', '잡화소모', 19
                     union all select '생활용품', '필기구', 20
                     union all select '패션/미용', '', 21
                     union all select '패션/미용', '의류', 22
                     union all select '패션/미용', '패션잡화', 23
                     union all select '패션/미용', '헤어/뷰티', 24
                     union all select '패션/미용', '세탁비', 25
                     union all select '건강', '', 26
                     union all select '건강', '병원', 27
                     union all select '건강', '약국', 28
                     union all select '건강', '운동', 29
                     union all select '건강', '운동기구', 30
                     union all select '건강', '다이어트', 31
                     union all select '교육', '', 32
                     union all select '교육', '학비', 33
                     union all select '교육', '학원비', 34
                     union all select '교육', '교재비', 35
                     union all select '육아', '', 36
                     union all select '교통/차량', '', 37
                     union all select '교통/차량', '대중교통', 38
                     union all select '교통/차량', '택시', 39
                     union all select '교통/차량', '주유', 40
                     union all select '교통/차량', '정비', 41
                     union all select '교통/차량', '렌트', 42
                     union all select '교통/차량', '주차비', 43
                     union all select '문화생활', '', 44
                     union all select '문화생활', '영화/공연', 45
                     union all select '문화생활', '도서', 46
                     union all select '문화생활', '취미', 47
                     union all select '문화생활', '게임', 48
                     union all select '문화생활', '어플', 49
                     union all select '여행', '', 50
                     union all select '경조사/모임', '', 51
                     union all select '경조사/모임', '경조사', 52
                     union all select '경조사/모임', '선물', 53
                     union all select '경조사/모임', '회비', 54
                     union all select '용돈', '', 55
                     union all select '구독', '', 56) v;

update ledger_categories
set sort_order = 57
where major = '기타'
  and minor = '';
