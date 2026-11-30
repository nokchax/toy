#!/bin/bash
# OpenSearch 준비: 로그 보관 정책(ISM, 하루마다 새 인덱스 · 14일 뒤 삭제), toy-logs 데이터 스트림 템플릿.
# 배포마다 돈다. 몇 번 돌아도 결과가 같다
set -euo pipefail
OS=http://opensearch:9200

call() { # call <method> <path> <json>
  local out code
  out=$(curl -sS -w '\n%{http_code}' -X "$1" "$OS$2" -H 'Content-Type: application/json' --data-binary "$3")
  code=${out##*$'\n'}
  if [[ $code != 2* ]]; then echo "$1 $2 → $code: $(head -c 500 <<< "${out%$'\n'*}")"; exit 1; fi
  echo "$1 ${2%%\?*} → $code"
}

for i in $(seq 1 60); do
  code=$(curl -sS -o /dev/null -w '%{http_code}' "$OS/_cluster/health?wait_for_status=yellow&timeout=5s" || true)
  [[ $code == 200 ]] && break
  [[ $i == 60 ]] && { echo "OpenSearch 가 5분 안에 준비되지 않음 (마지막 응답 $code)"; exit 1; }
  sleep 5
done

# 새로 생기는 인덱스에 자동으로 붙는다. 데이터 스트림은 이름(toy-logs)으로 맞추고, 백킹 인덱스 이름(.ds-toy-logs-*)도 함께 둔다
policy='{
  "policy": {
    "description": "toy 앱 로그: 하루마다 새 인덱스, 14일 뒤 삭제",
    "default_state": "hot",
    "states": [
      { "name": "hot", "actions": [ { "rollover": { "min_index_age": "1d" } } ],
        "transitions": [ { "state_name": "delete", "conditions": { "min_index_age": "14d" } } ] },
      { "name": "delete", "actions": [ { "delete": {} } ], "transitions": [] }
    ],
    "ism_template": [ { "index_patterns": ["toy-logs*", ".ds-toy-logs*"], "priority": 100 } ]
  }
}'
existing=$(curl -sS "$OS/_plugins/_ism/policies/toy-logs" || true)
if [[ $existing == *'"_seq_no"'* ]]; then
  seq=$(grep -o '"_seq_no":[0-9]*' <<< "$existing" | head -1 | cut -d: -f2)
  term=$(grep -o '"_primary_term":[0-9]*' <<< "$existing" | head -1 | cut -d: -f2)
  call PUT "/_plugins/_ism/policies/toy-logs?if_seq_no=$seq&if_primary_term=$term" "$policy"
else
  call PUT /_plugins/_ism/policies/toy-logs "$policy"
fi

# 정책보다 먼저 생긴 인덱스(또는 템플릿이 맞지 않던 때 생긴 인덱스)에도 붙인다. 이미 관리 중인 인덱스는 그대로 둔다
added=$(curl -sS -X POST "$OS/_plugins/_ism/add/.ds-toy-logs-*" -H "Content-Type: application/json" --data-binary '{"policy_id":"toy-logs"}' | grep -o '"updated_indices":[0-9]*' || true)
echo "ISM 정책을 기존 인덱스에 붙임: ${added:-"updated_indices":0}"

# 앱 로그(ECS JSON) 데이터 스트림. 노드가 하나라 복제본 0.
# 글자 필드는 기본 keyword (정확히 거르기), 본문 · 메시지처럼 긴 글은 text (단어로 찾기)
call PUT /_index_template/toy-logs '{
  "index_patterns": ["toy-logs*"],
  "data_stream": {},
  "priority": 500,
  "template": {
    "settings": { "number_of_replicas": 0 },
    "mappings": {
      "dynamic_templates": [
        { "strings": { "match_mapping_type": "string", "mapping": { "type": "keyword", "ignore_above": 1024 } } }
      ],
      "properties": {
        "@timestamp": { "type": "date" },
        "message": { "type": "text" },
        "error": { "properties": { "message": { "type": "text" }, "stack_trace": { "type": "text" } } },
        "http": { "properties": {
          "request": { "properties": { "body": { "properties": { "content": { "type": "text" } } } } },
          "response": { "properties": { "body": { "properties": { "content": { "type": "text" } } } } }
        } },
        "mcp": { "properties": { "result": { "type": "text" } } },
        "telegram": { "properties": { "text": { "type": "text" } } }
      }
    }
  }
}'
echo "OpenSearch 준비 끝"
