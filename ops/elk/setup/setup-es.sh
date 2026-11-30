#!/bin/bash
# Elasticsearch 준비: kibana_system 비밀번호, 로그 보관 정책(14일), toy-logs 데이터 스트림 템플릿.
# 배포마다 돈다. 몇 번 돌아도 결과가 같다. 요청 본문(비밀번호)은 출력하지 않는다
set -euo pipefail
ES=http://elasticsearch:9200

call() { # call <method> <path> <json>
  local out code
  out=$(curl -sS -w '\n%{http_code}' -u "elastic:${ELASTIC_PASSWORD}" -X "$1" "$ES$2" -H 'Content-Type: application/json' --data-binary "$3")
  code=${out##*$'\n'}
  if [[ $code != 2* ]]; then echo "$1 $2 → $code: $(head -c 500 <<< "${out%$'\n'*}")"; exit 1; fi
  echo "$1 $2 → $code"
}

for i in $(seq 1 60); do
  code=$(curl -sS -o /dev/null -w '%{http_code}' -u "elastic:${ELASTIC_PASSWORD}" "$ES/_cluster/health?wait_for_status=yellow&timeout=5s" || true)
  [[ $code == 200 ]] && break
  [[ $i == 60 ]] && { echo "Elasticsearch 가 5분 안에 준비되지 않음 (마지막 응답 $code)"; exit 1; }
  sleep 5
done

call POST /_security/user/kibana_system/_password "{\"password\":\"${KIBANA_SYSTEM_PASSWORD}\"}"

# 하루마다 새 인덱스, 14일 지나면 지운다
call PUT /_ilm/policy/toy-logs '{
  "policy": { "phases": {
    "hot": { "actions": { "rollover": { "max_age": "1d", "max_primary_shard_size": "5gb" } } },
    "delete": { "min_age": "14d", "actions": { "delete": {} } }
  } }
}'

# 앱 로그(ECS JSON) 데이터 스트림. 노드가 하나라 복제본 0.
# 글자 필드는 기본 keyword (정확히 거르기), 본문 · 메시지처럼 긴 글은 text (단어로 찾기)
call PUT /_index_template/toy-logs '{
  "index_patterns": ["toy-logs*"],
  "data_stream": {},
  "priority": 500,
  "template": {
    "settings": { "number_of_replicas": 0, "index.lifecycle.name": "toy-logs" },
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
echo "Elasticsearch 준비 끝"
