# 상주 Claude Code 세션 중계 (bot → HTTP → 채팅마다 claude -p 세션 하나, toy MCP 도구만)
# 인증은 구독 장기 토큰(CLAUDE_CODE_OAUTH_TOKEN, claude setup-token). 토큰이 없으면 꺼진 채로 떠 있고 bot 은 API 라우터로 처리한다
FROM node:24.22.3-bookworm-slim
RUN npm install -g @anthropic-ai/claude-code@2.1.332 && npm cache clean --force \
    && useradd --system --uid 1001 --create-home --home-dir /home/agent agent \
    && mkdir -p /app/logs && chown agent /app/logs
WORKDIR /app
COPY server.mjs gate.mjs system-prompt.md /app/
USER agent
# MCP_TOOL_TIMEOUT: 사람 확인(▶ 실행)을 기다리는 동안 권한 게이트 도구 호출이 끊기지 않게 (11분)
ENV HOME=/home/agent \
    MCP_TOOL_TIMEOUT=660000 \
    DISABLE_AUTOUPDATER=1
EXPOSE 8091
CMD ["node", "/app/server.mjs"]
