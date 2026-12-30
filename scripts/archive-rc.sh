#!/usr/bin/env bash
# 按 RC 归档的 Flyway 基线生成与校验（ADR-0063）。
#
# 用法：
#   scripts/archive-rc.sh generate rc.3 --version 20261224000000 [--dialect mysql]
#   scripts/archive-rc.sh verify rc.3 [--dialect mysql]
#
# 约定：
#   - 归档目录：backend/plugento-app/src/main/resources/db/archive/rc.N/<dialect>/（原始增量，只读留档）
#   - 活跃目录：backend/plugento-app/src/main/resources/db/migration/<dialect>/
#   - generate：把 archive/rc.1..rc.N/<dialect>/ 按版本顺序重放到临时库，dump 全量 schema 生成
#     V<version>__baseline_rcN.sql；--version 必须落在上一 RC 最后增量与本 RC 首个增量之间。
#   - verify：临时库 A 重放 rc.1..rc.N 归档增量，临时库 B 只跑基线，对比 schema 一致。
#   - 目前仅实现 mysql 方言（ArchiveTool 依赖 SHOW CREATE TABLE / mysqldump 等价导出）；postgres 方言的
#     基线生成/校验请在具备 pg_dump 的环境按 ADR-0087 与 spec/operations/testing-and-delivery.md 手工执行。
#   - 连接默认复用 backend/config/test-db.local.env（PLUGENTO_TEST_DB_*），只在该服务器上建/删临时库；
#     若该账号无 CREATE DATABASE 权限（远程共享测试账号即如此），可预先导出
#     PLUGENTO_TEST_DB_URL / PLUGENTO_TEST_DB_USER / PLUGENTO_TEST_DB_PASSWORD 指向有权限的实例（覆盖 env 文件）。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ENV_FILE="$ROOT/backend/config/test-db.local.env"

preset_url="${PLUGENTO_TEST_DB_URL:-}"
preset_user="${PLUGENTO_TEST_DB_USER-__unset__}"
preset_pass="${PLUGENTO_TEST_DB_PASSWORD-__unset__}"
if [[ -f "$ENV_FILE" ]]; then
  # shellcheck disable=SC1090
  source "$ENV_FILE"
fi
[[ -n "$preset_url" ]] && PLUGENTO_TEST_DB_URL="$preset_url"
[[ "$preset_user" != "__unset__" ]] && PLUGENTO_TEST_DB_USER="$preset_user"
[[ "$preset_pass" != "__unset__" ]] && PLUGENTO_TEST_DB_PASSWORD="$preset_pass"

if [[ -z "${PLUGENTO_TEST_DB_URL:-}" ]]; then
  echo "缺少 $ENV_FILE（或设置 PLUGENTO_TEST_DB_URL / PLUGENTO_TEST_DB_USER / PLUGENTO_TEST_DB_PASSWORD）" >&2
  exit 2
fi

# 只允许在本地实例或以 _test / _e2e 结尾的测试库所在实例上操作（同 test-db.sh）
case "$PLUGENTO_TEST_DB_URL" in
  *//127.0.0.1|*//127.0.0.1[:/?]*|*//localhost|*//localhost[:/?]*) ;;
  *)
    REMOTE_DB="$(echo "$PLUGENTO_TEST_DB_URL" | sed -E 's#.*//[^/]+/([^?]+).*#\1#')"
    case "$REMOTE_DB" in
      *_test|*_e2e|*_test_*) ;;
      *)
        echo "[archive-rc] 拒绝在疑似非测试库上操作（库名需以 _test 或 _e2e 结尾）：$REMOTE_DB" >&2
        exit 2
        ;;
    esac
    ;;
esac

driver="$(ls "$HOME/.m2/repository/com/mysql/mysql-connector-j"/*/mysql-connector-j-*.jar 2>/dev/null | tail -1 || true)"
[[ -n "$driver" ]] || { echo "找不到 mysql-connector-j jar（先在 backend 跑一次 mvn 下载依赖）" >&2; exit 2; }

export PLUGENTO_TEST_DB_URL
export PLUGENTO_TEST_DB_USER="${PLUGENTO_TEST_DB_USER:-}"
export PLUGENTO_TEST_DB_PASSWORD="${PLUGENTO_TEST_DB_PASSWORD:-}"

exec java -cp "$(cygpath -w "$driver" 2>/dev/null || echo "$driver")" \
  "$(cygpath -w "$ROOT/scripts/archive/ArchiveTool.java" 2>/dev/null || echo "$ROOT/scripts/archive/ArchiveTool.java")" \
  "$(cygpath -w "$ROOT" 2>/dev/null || echo "$ROOT")" "$@"
