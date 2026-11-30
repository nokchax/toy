#!/bin/sh
# 비밀번호(TOY_LOGS_PASSWORD)를 bcrypt 로 바꿔 Caddyfile 에 넘기고, 원문은 환경에서 지운다
set -eu
LOGS_PASSWORD_HASH=$(caddy hash-password --plaintext "$LOGS_PASSWORD")
export LOGS_PASSWORD_HASH
unset LOGS_PASSWORD
exec caddy run --config /etc/caddy/Caddyfile --adapter caddyfile
