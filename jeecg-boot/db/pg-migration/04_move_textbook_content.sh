#!/usr/bin/env bash
# ============================================================================
# 把教材内容 / 图谱 / 审核 11 张表从向量库（jeecg_pgvector）搬到业务库（jeecg_clean）
# ============================================================================
#
# 为什么单独一个脚本：
#   export_data.py 连的是 MySQL 源库，而这 11 张表本来就建在 PG 的 jeecg_pgvector 里，
#   所以要用 pg_dump 单独在两座 PG 之间搬，不能混进 MySQL 导出。
#
# 用法（在能同时连到两个库的机器上执行）：
#   export PG_SRC_PASSWORD='...'      # 向量库 jeecg_pgvector 账号密码
#   export PG_DST_PASSWORD='...'      # 业务库 jeecg_clean 账号密码
#   # 其余连接参数（host/port/user/db）有默认值，跨环境时显式 export 覆盖：
#   # PG_SRC_HOST / PG_SRC_PORT / PG_SRC_USER / PG_SRC_DB
#   # PG_DST_HOST / PG_DST_PORT / PG_DST_USER / PG_DST_DB
#   ./04_move_textbook_content.sh export          # 第 1 步：向量库导出数据
#   ./04_move_textbook_content.sh schema          # 第 2 步：业务库建表 + 视图
#   ./04_move_textbook_content.sh import          # 第 3 步：导入数据 + 自动对齐序列
#   ./04_move_textbook_content.sh verify          # 第 4 步：核对行数 + 核对序列
#   ./04_move_textbook_content.sh sync-sequences  # 可选：单独重对齐 bigserial 序列
#   ./04_move_textbook_content.sh drop            # 第 5 步：核对通过后删向量库旧表
#
# 每一步都可以单独重跑。唯一不可逆的是 drop：它会删除向量库里的旧表，
# 执行前要求人工输入 DROP 确认，请务必先跑完 verify。

set -euo pipefail

readonly SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
readonly SCHEMA_SQL="${SCRIPT_DIR}/../textbook-content-pg-schema.sql"
readonly DATA_FILE="${TMPDIR:-/tmp}/textbook_content_data.sql"

readonly PG_SRC_HOST="${PG_SRC_HOST:-39.108.97.75}"
readonly PG_SRC_PORT="${PG_SRC_PORT:-5432}"
readonly PG_SRC_USER="${PG_SRC_USER:-fmai}"
readonly PG_SRC_DB="${PG_SRC_DB:-jeecg_pgvector}"

readonly PG_DST_HOST="${PG_DST_HOST:-39.108.97.75}"
readonly PG_DST_PORT="${PG_DST_PORT:-5432}"
readonly PG_DST_USER="${PG_DST_USER:-fmai}"
readonly PG_DST_DB="${PG_DST_DB:-jeecg_clean}"

# 导入顺序固定：review_records 必须在 review_notices 之前，
# 因为 review_notices.resolved_record_id 外键引用 review_records(id)。
# 其余表之间没有外键，顺序只影响可读性。
readonly MOVED_TABLES=(
  textbook_books
  content_documents
  content_document_versions
  graph_meta
  graph_entities
  graph_relations
  graph_ops
  graph_snapshots
  review_records
  review_notices
  book_review_assignments
)

# 这 4 张表的主键是 bigserial，pg_dump --data-only 的 COPY 不会推进序列；
# 导入后必须把序列对齐到 max(id)，否则应用下一次 INSERT 会撞主键。
# 其余 7 张表主键是 text / uuid，没有序列。
readonly SERIAL_ID_TABLES=(
  content_document_versions
  graph_ops
  graph_snapshots
  book_review_assignments
)

require_password() {
  local variable_name="$1"
  if [[ -z "${!variable_name:-}" ]]; then
    echo "缺少环境变量 ${variable_name}，请先 export 再执行。" >&2
    exit 1
  fi
}

run_src_psql() {
  PGPASSWORD="${PG_SRC_PASSWORD}" psql -X -v ON_ERROR_STOP=1 \
    -h "${PG_SRC_HOST}" -p "${PG_SRC_PORT}" -U "${PG_SRC_USER}" -d "${PG_SRC_DB}" "$@"
}

run_dst_psql() {
  PGPASSWORD="${PG_DST_PASSWORD}" psql -X -v ON_ERROR_STOP=1 \
    -h "${PG_DST_HOST}" -p "${PG_DST_PORT}" -U "${PG_DST_USER}" -d "${PG_DST_DB}" "$@"
}

command_export() {
  require_password PG_SRC_PASSWORD
  echo "从 ${PG_SRC_DB} 导出 ${#MOVED_TABLES[@]} 张表 -> ${DATA_FILE}"
  local table_arguments=()
  for table_name in "${MOVED_TABLES[@]}"; do
    table_arguments+=(-t "public.${table_name}")
  done
  PGPASSWORD="${PG_SRC_PASSWORD}" pg_dump \
    -h "${PG_SRC_HOST}" -p "${PG_SRC_PORT}" -U "${PG_SRC_USER}" -d "${PG_SRC_DB}" \
    "${table_arguments[@]}" \
    --no-owner --no-privileges --data-only \
    -f "${DATA_FILE}"
  echo "导出完成：$(wc -l < "${DATA_FILE}" | tr -d ' ') 行"
}

command_schema() {
  require_password PG_DST_PASSWORD
  echo "在 ${PG_DST_DB} 执行建表脚本（幂等）"
  assert_generate_uuid_available
  run_dst_psql -f "${SCHEMA_SQL}"
}

# review_records / review_notices 的 id 依赖 gen_random_uuid()：
# PG 13+ 内置，13 以下需要 pgcrypto。这里先探测，避免建表到一半才报错。
assert_generate_uuid_available() {
  local probe_result
  if probe_result="$(run_dst_psql -tAc "SELECT gen_random_uuid()" 2>&1)"; then
    return 0
  fi
  echo "业务库不支持 gen_random_uuid()（通常是 PostgreSQL 低于 13 且未安装 pgcrypto）。" >&2
  echo "请先用超级用户执行：CREATE EXTENSION IF NOT EXISTS pgcrypto;" >&2
  echo "探测错误：${probe_result}" >&2
  exit 1
}

command_import() {
  require_password PG_DST_PASSWORD
  if [[ ! -f "${DATA_FILE}" ]]; then
    echo "找不到 ${DATA_FILE}，请先执行 export。" >&2
    exit 1
  fi
  local existing
  existing="$(run_dst_psql -tAc \
    "SELECT count(*) FROM public.textbook_books")"
  local existing_reviews
  existing_reviews="$(run_dst_psql -tAc \
    "SELECT count(*) FROM public.review_records")"
  if [[ "${existing}" != "0" || "${existing_reviews}" != "0" ]]; then
    echo "业务库教材相关表已有数据（textbook_books=${existing}，review_records=${existing_reviews}）。" >&2
    echo "确认要覆盖时请人工清空后重跑。" >&2
    exit 1
  fi
  # session_replication_role=replica 临时关闭外键触发器，让 pg_dump 数据按任意顺序插入都能通过；
  # SET LOCAL 只在本事务内生效，导入结束（含失败回滚）后由 PostgreSQL 自动恢复。
  echo "导入 ${DATA_FILE} -> ${PG_DST_DB}（单事务，导入期间暂停外键触发器）"
  run_dst_psql \
    -c "BEGIN; SET LOCAL session_replication_role = replica;" \
    -f "${DATA_FILE}" \
    -c "COMMIT;"
  echo "导入完成，同步 bigserial 序列…"
  command_sync_sequences
  echo "序列已对齐。请执行 verify 核对行数与序列。"
}

# 把每张表的自增序列推到 max(id)：setval(sequence, max(id), true) 表示「已用到 max(id)」，
# 下一个 nextval 返回 max(id)+1。空表（max 为 0 或 NULL）不动序列，避免把序列拨到 0。
command_sync_sequences() {
  require_password PG_DST_PASSWORD
  local table_name sequence_name maximum_id
  for table_name in "${SERIAL_ID_TABLES[@]}"; do
    sequence_name="$(run_dst_psql -tAc \
      "SELECT pg_get_serial_sequence('public.${table_name}', 'id')")"
    if [[ -z "${sequence_name}" ]]; then
      echo "警告：${table_name}.id 没有对应序列，跳过。" >&2
      continue
    fi
    maximum_id="$(run_dst_psql -tAc \
      "SELECT COALESCE(max(id), 0) FROM public.${table_name}")"
    if [[ "${maximum_id}" == "0" ]]; then
      echo "  ${table_name}: 空表，序列保持原值。"
      continue
    fi
    run_dst_psql -tAc \
      "SELECT setval('${sequence_name}', ${maximum_id}, true)" >/dev/null
    echo "  ${table_name}: 序列 ${sequence_name} -> ${maximum_id}（下一个为 $((maximum_id + 1))）"
  done
}

command_verify() {
  require_password PG_SRC_PASSWORD
  require_password PG_DST_PASSWORD
  local failed=0
  printf '%-32s %10s %10s\n' "table" "source" "target"
  for table_name in "${MOVED_TABLES[@]}"; do
    local source_count target_count
    source_count="$(run_src_psql -tAc "SELECT count(*) FROM public.${table_name}")"
    target_count="$(run_dst_psql -tAc "SELECT count(*) FROM public.${table_name}")"
    printf '%-32s %10s %10s\n' "${table_name}" "${source_count}" "${target_count}"
    if [[ "${source_count}" != "${target_count}" ]]; then
      failed=1
    fi
  done
  if [[ "${failed}" -ne 0 ]]; then
    echo "存在行数不一致的表，请勿删除向量库旧表。" >&2
    exit 1
  fi
  echo "全部一致。"
  command_verify_sequences
}

# 序列必须大于等于当前 max(id)（下一个 nextval 不应被已占用的 id 挡住）。
command_verify_sequences() {
  local table_name sequence_name sequence_value maximum_id
  for table_name in "${SERIAL_ID_TABLES[@]}"; do
    sequence_name="$(run_dst_psql -tAc \
      "SELECT pg_get_serial_sequence('public.${table_name}', 'id')")"
    maximum_id="$(run_dst_psql -tAc \
      "SELECT COALESCE(max(id), 0) FROM public.${table_name}")"
    sequence_value="$(run_dst_psql -tAc \
      "SELECT CASE WHEN is_called THEN last_value ELSE last_value - 1 END FROM ${sequence_name}")"
    if [[ "${maximum_id}" -gt "${sequence_value}" ]]; then
      echo "序列未对齐：${table_name} 序列当前值=${sequence_value}，但表里 max(id)=${maximum_id}。" >&2
      echo "请先执行 sync-sequences 再继续。" >&2
      exit 1
    fi
    echo "  序列 OK：${table_name} 序列=${sequence_value} >= max(id)=${maximum_id}"
  done
}

command_drop() {
  require_password PG_SRC_PASSWORD
  echo "即将从 ${PG_SRC_DB} 删除 ${#MOVED_TABLES[@]} 张表与 review_latest 视图。"
  echo "请确认已执行 verify 且业务库功能验证通过。输入 DROP 继续："
  read -r confirmation
  if [[ "${confirmation}" != "DROP" ]]; then
    echo "已取消。"
    exit 0
  fi
  run_src_psql <<'SQL'
BEGIN;
DROP VIEW IF EXISTS public.review_latest;
DROP TABLE IF EXISTS
  public.review_notices,
  public.review_records,
  public.book_review_assignments,
  public.graph_snapshots,
  public.graph_ops,
  public.graph_relations,
  public.graph_entities,
  public.graph_meta,
  public.content_document_versions,
  public.content_documents,
  public.textbook_books;
COMMIT;
SQL
  echo "已删除。向量库现在只保留 embeddings 系列表。"
}

main() {
  local action="${1:-}"
  case "${action}" in
    export) command_export ;;
    schema) command_schema ;;
    import) command_import ;;
    sync-sequences) command_sync_sequences ;;
    verify) command_verify ;;
    drop) command_drop ;;
    *)
      sed -n '2,22p' "${BASH_SOURCE[0]}"
      exit 1
      ;;
  esac
}

main "$@"
