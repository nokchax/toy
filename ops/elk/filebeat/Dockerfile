# 앱 파일 로그(logs 볼륨) → Elasticsearch 의 toy-logs 데이터 스트림
# Filebeat 는 설정 파일이 root(또는 실행 사용자) 소유이고 다른 사용자가 쓸 수 없어야 읽는다
FROM elastic/filebeat:9.5.7
COPY --chown=root:root --chmod=0644 filebeat.yml /usr/share/filebeat/filebeat.yml
