#!/bin/sh
# Pi 运行底座：按 OPENAI_* 环境变量写入 Pi 自定义 provider 配置后启动 pi-acp。
set -eu
umask 077
: "${OPENAI_BASE_URL:?OPENAI_BASE_URL is required}"
: "${OPENAI_MODEL:?OPENAI_MODEL is required}"
: "${OPENAI_API_KEY:?OPENAI_API_KEY is required}"
DIR="${PI_CODING_AGENT_DIR:-/root/.pi/agent}"
json_escape() { printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g' -e ':a;N;$!ba;s/\n/\\n/g'; }
BASE_URL="$(json_escape "$OPENAI_BASE_URL")"
API_KEY="$(json_escape "$OPENAI_API_KEY")"
MODEL="$(json_escape "$OPENAI_MODEL")"
mkdir -p "$DIR"
cat > "$DIR/models.json" <<JSON
{
  "providers": {
    "custom": {
      "baseUrl": "${BASE_URL}",
      "api": "openai-completions",
      "apiKey": "${API_KEY}",
      "compat": { "supportsDeveloperRole": false, "supportsReasoningEffort": false },
      "models": [
        { "id": "${MODEL}", "name": "${MODEL}", "reasoning": false, "input": ["text"], "contextWindow": 128000, "maxTokens": 8192 }
      ]
    }
  }
}
JSON
cat > "$DIR/settings.json" <<JSON
{ "defaultProvider": "custom", "defaultModel": "${MODEL}", "quietStartup": true }
JSON
exec pi-acp "$@"
