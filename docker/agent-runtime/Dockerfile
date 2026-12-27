# Plugento 外部运行底座镜像：包含 Claude Code（OpenClaude + claude-code-acp）、Codex（codex-acp）、Pi（pi-acp）及 CA 证书。
ARG NODE_IMAGE=node:22-bookworm-slim
FROM ${NODE_IMAGE}
ARG NPM_REGISTRY=https://registry.npmjs.org
ARG CLAUDE_CODE_ACP_VERSION=0.16.2
ARG CODEX_ACP_VERSION=2.17.0
ARG OPENCLAUDE_VERSION=0.39.1
ARG PI_CODING_AGENT_VERSION=1.11.0
ARG PI_ACP_VERSION=0.0.36
RUN npm config set registry ${NPM_REGISTRY} \
 && npm install -g --no-audit --no-fund \
    @zed-industries/claude-code-acp@${CLAUDE_CODE_ACP_VERSION} \
    @agentclientprotocol/codex-acp@${CODEX_ACP_VERSION} \
    @twigpine/openclaude@${OPENCLAUDE_VERSION} \
    @earendil-works/pi-coding-agent@${PI_CODING_AGENT_VERSION} \
    pi-acp@${PI_ACP_VERSION} \
 && npm cache clean --force
RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates \
 && rm -rf /var/lib/apt/lists/*
COPY plugento-claude-acp.sh plugento-codex-acp.sh plugento-pi-acp.sh plugento-acp-ws-bridge.mjs /usr/local/bin/
RUN chmod +x /usr/local/bin/plugento-claude-acp.sh /usr/local/bin/plugento-codex-acp.sh /usr/local/bin/plugento-pi-acp.sh /usr/local/bin/plugento-acp-ws-bridge.mjs
WORKDIR /workspace
