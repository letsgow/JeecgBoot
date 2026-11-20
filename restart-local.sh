#!/usr/bin/env bash
# 本地测试环境一键重启脚本（支持前后端与本地中间件）
#
# 用法:
#   ./restart-local.sh                # 一键重启前后端（默认增量打包后端并确保本地 DB 已启动）
#   ./restart-local.sh backend        # 仅重启后端
#   ./restart-local.sh frontend       # 仅重启前端
#   ./restart-local.sh stop           # 停止前后端进程
#   ./restart-local.sh status         # 查看前后端与本地中间件状态
#
# 可选参数:
#   --no-build    跳过 Maven 打包，直接重启已有 jar（需已打包过）
#   --clean       后端执行 mvn clean package（默认增量 package，更快）
#   --with-db     强制重启本地 Docker 中间件（MySQL / Redis / PGVector）
#   --skip-db     跳过本地 Docker 中间件检查（如使用本机自装数据库）

set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
BACKEND_DIR="$ROOT_DIR/jeecg-boot"
BACKEND_JAR="$BACKEND_DIR/jeecg-module-system/jeecg-system-start/target/jeecg-system-start-3.9.5.jar"
FRONTEND_DIR="$ROOT_DIR/jeecgboot-vue3"
COMPOSE_FILE="$ROOT_DIR/docker-compose.local.yml"

LOG_DIR="$ROOT_DIR/logs/local"
BACKEND_LOG="$LOG_DIR/backend.log"
BACKEND_PID_FILE="$LOG_DIR/backend.pid"
FRONTEND_LOG="$LOG_DIR/frontend.log"
FRONTEND_PID_FILE="$LOG_DIR/frontend.pid"

BACKEND_PORT=5090
FRONTEND_PORT=3100
SPRING_PROFILE="local"

ACTION="all"
DO_BUILD=true
DO_CLEAN=false
WITH_DB=false
SKIP_DB=false

RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[0;33m'
CYAN='\033[0;36m'
NC='\033[0m'

log_info()  { echo -e "${CYAN}[INFO]${NC} $*"; }
log_ok()    { echo -e "${GREEN}[OK]${NC} $*"; }
log_warn()  { echo -e "${YELLOW}[WARN]${NC} $*"; }
log_err()   { echo -e "${RED}[ERROR]${NC} $*" >&2; }

usage() {
  sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//'
}

for arg in "$@"; do
  case "$arg" in
    all|backend|frontend|stop|status)
      ACTION="$arg"
      ;;
    --no-build)
      DO_BUILD=false
      ;;
    --clean)
      DO_CLEAN=true
      ;;
    --with-db)
      WITH_DB=true
      ;;
    --skip-db)
      SKIP_DB=true
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      log_err "未知参数: $arg"
      usage
      exit 1
      ;;
  esac
done

mkdir -p "$LOG_DIR"

require_cmd() {
  command -v "$1" >/dev/null 2>&1 || {
    log_err "未找到命令 '$1'，请先安装并确保其在 PATH 中。"
    exit 1
  }
}

resolve_mvn() {
  if [[ -n "${MVN_CMD:-}" ]] && [[ -x "$MVN_CMD" ]]; then
    echo "$MVN_CMD"
    return 0
  fi
  if command -v mvn >/dev/null 2>&1; then
    command -v mvn
    return 0
  fi
  if [[ -x "$BACKEND_DIR/mvnw" ]]; then
    echo "$BACKEND_DIR/mvnw"
    return 0
  fi
  local candidate
  for candidate in \
    "$HOME/.sdkman/candidates/maven/current/bin/mvn" \
    "/Applications/IntelliJ IDEA.app/Contents/plugins/maven/lib/maven3/bin/mvn" \
    "/Applications/IntelliJ IDEA CE.app/Contents/plugins/maven/lib/maven3/bin/mvn"; do
    if [[ -x "$candidate" ]]; then
      echo "$candidate"
      return 0
    fi
  done
  log_err "未找到 Maven (mvn)。可执行 'brew install maven' / 'sdk install maven'，或通过 MVN_CMD=/path/to/mvn 指定。"
  exit 1
}

docker_compose_cmd() {
  if docker compose version >/dev/null 2>&1; then
    docker compose "$@"
  elif command -v docker-compose >/dev/null 2>&1; then
    docker-compose "$@"
  else
    log_err "未找到 docker compose 或 docker-compose。"
    exit 1
  fi
}

port_pids() {
  local port="$1"
  lsof -tiTCP:"$port" -sTCP:LISTEN 2>/dev/null || true
}

stop_service() {
  local name="$1"
  local pid_file="$2"
  local port="$3"
  local pids=()

  if [[ -f "$pid_file" ]]; then
    local saved_pid
    saved_pid="$(cat "$pid_file" 2>/dev/null || true)"
    if [[ -n "$saved_pid" ]] && kill -0 "$saved_pid" 2>/dev/null; then
      pids+=("$saved_pid")
    fi
    rm -f "$pid_file"
  fi

  local p
  for p in $(port_pids "$port"); do
    if [[ ! " ${pids[*]:-} " =~ " ${p} " ]]; then
      pids+=("$p")
    fi
  done

  if [[ ${#pids[@]} -eq 0 ]]; then
    log_info "${name} 未在运行"
    return 0
  fi

  log_info "停止 ${name} (PID: ${pids[*]})..."
  kill "${pids[@]}" 2>/dev/null || true

  local i
  for i in $(seq 1 15); do
    local alive=false
    for p in "${pids[@]}"; do
      if kill -0 "$p" 2>/dev/null; then
        alive=true
        break
      fi
    done
    if [[ "$alive" == false ]]; then
      log_ok "${name} 已停止"
      return 0
    fi
    sleep 1
  done

  log_warn "${name} 未在 15s 内退出，执行强制终止..."
  kill -9 "${pids[@]}" 2>/dev/null || true
  sleep 1
  log_ok "${name} 已强制停止"
}

wait_for_port() {
  local name="$1"
  local port="$2"
  local pid_file="$3"
  local log_file="$4"
  local timeout="${5:-90}"
  local elapsed=0

  while [[ $elapsed -lt $timeout ]]; do
    if [[ -n "$(port_pids "$port")" ]]; then
      log_ok "${name} 已就绪 (端口: ${port})"
      return 0
    fi
    if [[ -f "$pid_file" ]]; then
      local pid
      pid="$(cat "$pid_file" 2>/dev/null || true)"
      if [[ -n "$pid" ]] && ! kill -0 "$pid" 2>/dev/null; then
        log_err "${name} 启动失败（进程已退出），最近日志如下："
        tail -n 40 "$log_file" || true
        return 1
      fi
    fi
    sleep 1
    elapsed=$((elapsed + 1))
  done

  log_err "${name} 等待端口 ${port} 超时 (${timeout}s)，请查看日志: ${log_file}"
  return 1
}

ensure_local_db() {
  if [[ "$SKIP_DB" == true ]]; then
    log_info "已跳过本地 Docker 中间件检查 (--skip-db)"
    return 0
  fi

  require_cmd docker

  if [[ "$WITH_DB" == true ]]; then
    log_info "重启本地 Docker 中间件 (MySQL / Redis / PGVector)..."
    docker_compose_cmd -f "$COMPOSE_FILE" restart
  else
    log_info "确保本地 Docker 中间件已启动..."
    docker_compose_cmd -f "$COMPOSE_FILE" up -d
  fi

  log_info "等待本地 MySQL (13306) 就绪..."
  local i
  for i in $(seq 1 60); do
    if docker exec jeecg-local-mysql mysqladmin ping -h localhost -uroot -proot --silent >/dev/null 2>&1; then
      log_ok "本地中间件已就绪 (MySQL:13306 / Redis:16379 / PGVector:15432)"
      return 0
    fi
    sleep 2
  done

  log_warn "MySQL 健康检查超时，可能仍在首次初始化 SQL，将继续启动后端（如失败请稍后重试或查看 docker logs jeecg-local-mysql）"
}

restart_backend() {
  require_cmd java
  stop_service "后端 (jeecg-system)" "$BACKEND_PID_FILE" "$BACKEND_PORT"

  if [[ "$DO_BUILD" == true ]] || [[ ! -f "$BACKEND_JAR" ]]; then
    local mvn_bin
    mvn_bin="$(resolve_mvn)"
    local mvn_goals=(package)
    if [[ "$DO_CLEAN" == true ]]; then
      mvn_goals=(clean package)
    fi
    log_info "使用 Maven: ${mvn_bin}"
    log_info "编译打包后端 (mvn ${mvn_goals[*]} -P${SPRING_PROFILE} -DskipTests)..."
    (cd "$BACKEND_DIR" && "$mvn_bin" "${mvn_goals[@]}" -P"$SPRING_PROFILE" -DskipTests)
  else
    log_info "跳过打包，直接复用已有 jar: $BACKEND_JAR"
  fi

  if [[ ! -f "$BACKEND_JAR" ]]; then
    log_err "未找到后端 jar: $BACKEND_JAR"
    exit 1
  fi

  log_info "启动后端 (profile=${SPRING_PROFILE}, port=${BACKEND_PORT})..."
  nohup java -Xms512m -Xmx1024m \
    -Dspring.profiles.active="$SPRING_PROFILE" \
    -DsocksNonProxyHosts="localhost|127.*|[::1]" \
    -jar "$BACKEND_JAR" \
    >"$BACKEND_LOG" 2>&1 &
  echo $! >"$BACKEND_PID_FILE"

  wait_for_port "后端 (jeecg-system)" "$BACKEND_PORT" "$BACKEND_PID_FILE" "$BACKEND_LOG" 120
}

restart_frontend() {
  require_cmd pnpm
  stop_service "前端 (jeecgboot-vue3)" "$FRONTEND_PID_FILE" "$FRONTEND_PORT"

  if [[ ! -d "$FRONTEND_DIR/node_modules" ]]; then
    log_info "首次运行，安装前端依赖 (pnpm install)..."
    (cd "$FRONTEND_DIR" && pnpm install)
  fi

  log_info "启动前端开发服务 (port=${FRONTEND_PORT})..."
  (
    cd "$FRONTEND_DIR"
    nohup pnpm run dev >"$FRONTEND_LOG" 2>&1 &
    echo $! >"$FRONTEND_PID_FILE"
  )

  wait_for_port "前端 (jeecgboot-vue3)" "$FRONTEND_PORT" "$FRONTEND_PID_FILE" "$FRONTEND_LOG" 60
}

show_status() {
  echo "========== 本地环境状态 =========="
  local bp fp
  bp="$(port_pids "$BACKEND_PORT")"
  fp="$(port_pids "$FRONTEND_PORT")"
  if [[ -n "$bp" ]]; then
    echo -e "后端 (:${BACKEND_PORT}): ${GREEN}运行中${NC} (PID: ${bp//$'\n'/, })"
  else
    echo -e "后端 (:${BACKEND_PORT}): ${RED}未运行${NC}"
  fi
  if [[ -n "$fp" ]]; then
    echo -e "前端 (:${FRONTEND_PORT}): ${GREEN}运行中${NC} (PID: ${fp//$'\n'/, })"
  else
    echo -e "前端 (:${FRONTEND_PORT}): ${RED}未运行${NC}"
  fi
  if command -v docker >/dev/null 2>&1; then
    echo "--- Docker 中间件 ---"
    docker_compose_cmd -f "$COMPOSE_FILE" ps || true
  fi
  echo "=================================="
}

case "$ACTION" in
  stop)
    stop_service "后端 (jeecg-system)" "$BACKEND_PID_FILE" "$BACKEND_PORT"
    stop_service "前端 (jeecgboot-vue3)" "$FRONTEND_PID_FILE" "$FRONTEND_PORT"
    ;;
  status)
    show_status
    ;;
  backend)
    ensure_local_db
    restart_backend
    ;;
  frontend)
    restart_frontend
    ;;
  all)
    ensure_local_db
    restart_backend
    restart_frontend
    echo
    log_ok "本地测试环境重启完成！"
    echo "  前端地址: http://localhost:${FRONTEND_PORT}"
    echo "  后端接口: http://localhost:${BACKEND_PORT}/jeecg-boot"
    echo "  后端日志: tail -f ${BACKEND_LOG}"
    echo "  前端日志: tail -f ${FRONTEND_LOG}"
    ;;
esac
