#!/bin/bash
# Kibana 준비: 앱 로그를 볼 데이터 뷰(toy-logs*)를 만든다. 이미 있으면 그대로 둔다
set -euo pipefail
KB=http://kibana:5601

for i in $(seq 1 60); do
  code=$(curl -sS -o /dev/null -w '%{http_code}' -u "elastic:${ELASTIC_PASSWORD}" "$KB/api/status" || true)
  [[ $code == 200 ]] && break
  [[ $i == 60 ]] && { echo "Kibana 가 5분 안에 준비되지 않음 (마지막 응답 $code)"; exit 1; }
  sleep 5
done

code=$(curl -sS -o /dev/null -w '%{http_code}' -u "elastic:${ELASTIC_PASSWORD}" "$KB/api/data_views/data_view/toy-logs")
if [[ $code == 200 ]]; then echo "데이터 뷰 toy-logs 있음"; exit 0; fi

code=$(curl -sS -o /dev/null -w '%{http_code}' -u "elastic:${ELASTIC_PASSWORD}" -X POST "$KB/api/data_views/data_view" \
  -H 'kbn-xsrf: true' -H 'Content-Type: application/json' \
  --data-binary '{"data_view":{"id":"toy-logs","name":"toy 앱 로그","title":"toy-logs*","timeFieldName":"@timestamp"}}')
[[ $code == 200 ]] || { echo "데이터 뷰를 만들지 못함 ($code)"; exit 1; }
echo "데이터 뷰 toy-logs 만듦"
