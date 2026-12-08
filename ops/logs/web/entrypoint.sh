#!/bin/sh
set -eu
LOGS_PASSWORD_HASH=$(caddy hash-password --plaintext "$LOGS_PASSWORD")
export LOGS_PASSWORD_HASH
unset LOGS_PASSWORD
exec caddy run --config /etc/caddy/Caddyfile --adapter caddyfile
