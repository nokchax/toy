# OpenSearch · Dashboards 준비 스크립트를 담은 일회용 이미지. compose 의 logs-setup · dashboards-setup 이 쓴다
# OpenSearch 이미지(curl · bash 포함)를 그대로 써서 따로 받는 이미지를 늘리지 않는다
FROM opensearchproject/opensearch:3.10.1
COPY --chmod=0755 setup-opensearch.sh setup-dashboards.sh /setup/
ENTRYPOINT []
