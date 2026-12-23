#!/bin/sh
# Codex 运行底座：按 OPENAI_* 环境变量写入 Codex 自定义 provider 配置后启动 codex-acp（OpenAI Responses API）。
set -eu
: "${OPENAI_BASE_URL:?OPENAI_BASE_URL is required}"
: "${OPENAI_MODEL:?OPENAI_MODEL is required}"
toml_escape() { printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g'; }
MODEL="$(toml_escape "$OPENAI_MODEL")"
BASE_URL="$(toml_escape "$OPENAI_BASE_URL")"
mkdir -p /root/.codex
cat > /root/.codex/config.toml <<TOML
model = "${MODEL}"
model_provider = "custom"
[model_providers.custom]
name = "custom"
base_url = "${BASE_URL}"
env_key = "OPENAI_API_KEY"
wire_api = "responses"
TOML
exec codex-acp "$@"
