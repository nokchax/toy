# Elasticsearch · Kibana 준비 스크립트를 담은 일회용 이미지. compose 의 es-setup · kibana-setup 이 쓴다
# Elasticsearch 이미지(curl 포함)를 그대로 써서 따로 받는 이미지를 늘리지 않는다
FROM elasticsearch:9.5.7
COPY --chmod=0755 setup-es.sh setup-kibana.sh /setup/
