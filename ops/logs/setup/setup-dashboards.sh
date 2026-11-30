#!/bin/bash
# Dashboards 준비: 앱 로그 인덱스 패턴(toy-logs*)을 만들고 기본으로 둔다. 이미 있으면 그대로 둔다
set -euo pipefail
DB=http://opensearch-dashboards:5601

for i in $(seq 1 60); do
  code=$(curl -sS -o /dev/null -w '%{http_code}' "$DB/api/status" || true)
  [[ $code == 200 ]] && break
  [[ $i == 60 ]] && { echo "Dashboards 가 5분 안에 준비되지 않음 (마지막 응답 $code)"; exit 1; }
  sleep 5
done

code=$(curl -sS -o /dev/null -w '%{http_code}' -X POST "$DB/api/saved_objects/index-pattern/toy-logs" \
  -H 'osd-xsrf: true' -H 'Content-Type: application/json' \
  --data-binary '{"attributes":{"title":"toy-logs*","timeFieldName":"@timestamp"}}')
case $code in
  200) echo "인덱스 패턴 toy-logs 만듦" ;;
  409) echo "인덱스 패턴 toy-logs 있음" ;;
  *) echo "인덱스 패턴을 만들지 못함 ($code)"; exit 1 ;;
esac

code=$(curl -sS -o /dev/null -w '%{http_code}' -X POST "$DB/api/opensearch-dashboards/settings" \
  -H 'osd-xsrf: true' -H 'Content-Type: application/json' --data-binary '{"changes":{"defaultIndex":"toy-logs"}}')
[[ $code == 200 ]] || { echo "기본 인덱스 패턴을 정하지 못함 ($code)"; exit 1; }
echo "Dashboards 준비 끝"
