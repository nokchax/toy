# Dashboards 앞의 로그인(basic auth). Dashboards 는 보안 플러그인을 끄고 이 뒤에만 둔다
FROM caddy:2.11.9-alpine
COPY Caddyfile /etc/caddy/Caddyfile
COPY --chmod=0755 entrypoint.sh /entrypoint.sh
ENTRYPOINT ["/entrypoint.sh"]
