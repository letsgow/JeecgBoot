#!/usr/bin/env bash
#
# JeecgBoot backend jar - deploy and operations script.
#
# Written for the Alibaba Cloud Yunxiao "host deploy" task, but usable directly
# on the server for day to day operations and rollbacks.
#
# The production configuration ships inside the jar (classpath:/application-prod.yml),
# so there is no configuration file to maintain on the server.
#
# Managed layout (every path can be overridden with an environment variable):
#
#   /var/www/jeecg-boot/
#   |-- app/                              <- the process working directory
#   |   |-- jeecg-system-start.jar        current running jar
#   |   |-- jeecg-system-start.pid
#   |   |-- config/                       optional key by key override, empty by default
#   |   `-- backup/                       previous versions + .latest marker
#   |-- logs/                             console.log + logback output ("../logs")
#   `-- incoming/                         artifact downloaded by the pipeline
#
# The jar runs with app/ as its working directory, so logback writes to ../logs.
# An optional ./config/application-prod.yml would override the jar configuration
# key by key, but this deployment does not need one.
#
# Usage:
#   deploy.sh              deploy the newest artifact found under $PWD
#   deploy.sh deploy       same as above (what the pipeline calls)
#   deploy.sh start        start the installed jar
#   deploy.sh stop         graceful stop (SIGTERM, then SIGKILL)
#   deploy.sh restart      stop + start
#   deploy.sh status       process / port / health overview
#   deploy.sh rollback     swap the current jar with the previous backup
#   deploy.sh logs         tail the console log
#   deploy.sh help
#
set -euo pipefail

# ------------------------------ tunables ------------------------------
APP_HOME="${APP_HOME:-/var/www/jeecg-boot}"
APP_DIR="${APP_DIR:-${APP_HOME}/app}"
CONFIG_DIR="${CONFIG_DIR:-${APP_DIR}/config}"
LOG_DIR="${LOG_DIR:-${APP_HOME}/logs}"
BACKUP_DIR="${BACKUP_DIR:-${APP_DIR}/backup}"
INCOMING_DIR="${INCOMING_DIR:-${APP_HOME}/incoming}"

INSTALLED_JAR="${INSTALLED_JAR:-${APP_DIR}/jeecg-system-start.jar}"
PID_FILE="${PID_FILE:-${APP_DIR}/jeecg-system-start.pid}"
CONSOLE_LOG="${CONSOLE_LOG:-${LOG_DIR}/console.log}"

SPRING_PROFILE="${SPRING_PROFILE:-prod}"
# Health checks must match server.port in application-prod.yml.
SERVER_PORT="${SERVER_PORT:-5090}"
CONTEXT_PATH="${CONTEXT_PATH:-/jeecg-boot}"
HEALTH_CHECK_URL="${HEALTH_CHECK_URL:-http://127.0.0.1:${SERVER_PORT}${CONTEXT_PATH}/sys/randomImage/deploy-health}"

# 默认按小内存档启动（2C2G，或与其他项目共用一台机器时）。
# 注意 -Xmx 只限制 Java 堆：进程 RSS 还会多出 metaspace / code cache / 堆外内存 / 线程栈，
# 这套依赖（JimuReport + JimuBI + langchain4j + Tika）大约再加 400MB。
# 启动阶段 OOM 或健康检查超时，就把 -Xmx 提到 768m；临时调整可在流水线里 export JVM_OPTS 覆盖。
JVM_OPTS="${JVM_OPTS:--Xms512m -Xmx1524m -Xss512k -XX:MaxMetaspaceSize=320m -XX:MaxDirectMemorySize=96m -XX:CICompilerCount=2 -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=${LOG_DIR} -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai}"

HEALTH_CHECK_TIMEOUT="${HEALTH_CHECK_TIMEOUT:-300}"
HEALTH_CHECK_INTERVAL="${HEALTH_CHECK_INTERVAL:-5}"
STOP_TIMEOUT="${STOP_TIMEOUT:-45}"
KEEP_BACKUPS="${KEEP_BACKUPS:-5}"
MIN_JAR_SIZE_MB="${MIN_JAR_SIZE_MB:-30}"

JAVA_CMD=""

# ------------------------------ helpers ------------------------------
log() {
  printf '[%s] %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$*"
}

die() {
  log "ERROR: $*" >&2
  exit 1
}

usage() {
  sed -n '3,35p' "$0" | sed 's/^# \{0,1\}//'
}

resolve_java_cmd() {
  local candidate=""
  if [[ -n "${JAVA_BIN:-}" ]]; then
    candidate="${JAVA_BIN}"
  elif [[ -n "${JAVA_HOME:-}" && -x "${JAVA_HOME}/bin/java" ]]; then
    candidate="${JAVA_HOME}/bin/java"
  else
    candidate="$(command -v java || true)"
  fi
  if [[ -z "$candidate" || ! -x "$candidate" ]]; then
    die "no java executable found, install JDK 17+ or export JAVA_HOME / JAVA_BIN"
  fi
  printf '%s' "$candidate"
}

assert_java_17_or_newer() {
  local java_cmd="$1"
  local version_line
  local major
  # "|| true" keeps pipefail from aborting the script before we can explain the problem.
  version_line="$("$java_cmd" -version 2>&1 | head -n 1 || true)"
  major="$(printf '%s' "$version_line" | sed -n 's/.*version "\([0-9][0-9]*\).*/\1/p')"
  if [[ -z "$major" ]]; then
    die "cannot parse the java version from: $version_line"
  fi
  if (( major < 17 )); then
    die "JDK 17+ is required (Spring Boot 4 / JeecgBoot 3.9.5), but found: $version_line"
  fi
  log "java runtime: $version_line ($java_cmd)"
}

prepare_java() {
  if [[ -n "$JAVA_CMD" ]]; then
    return 0
  fi
  JAVA_CMD="$(resolve_java_cmd)"
  assert_java_17_or_newer "$JAVA_CMD"
}

read_pid_file() {
  if [[ ! -f "$PID_FILE" ]]; then
    return 0
  fi
  tr -cd '0-9' < "$PID_FILE"
}

# Prints the pid of the running application, or nothing when it is not running.
# Falls back to a command line scan because wrapper processes (setsid) can exit.
detect_running_pid() {
  local pid
  pid="$(read_pid_file)"
  if [[ -n "$pid" ]] && kill -0 "$pid" 2>/dev/null && process_is_our_app "$pid"; then
    printf '%s' "$pid"
    return 0
  fi
  if command -v pgrep >/dev/null 2>&1; then
    pid="$(pgrep -f "jar ${INSTALLED_JAR}" 2>/dev/null | head -n 1 || true)"
    if [[ -n "$pid" ]]; then
      printf '%s' "$pid"
      return 0
    fi
  fi
  return 1
}

process_is_our_app() {
  local pid="$1"
  if [[ ! -r "/proc/${pid}/cmdline" ]]; then
    # /proc is unavailable (non Linux); trust kill -0 above.
    return 0
  fi
  tr '\0' ' ' < "/proc/${pid}/cmdline" | grep -q 'jeecg-system-start'
}

is_running() {
  local pid
  pid="$(detect_running_pid)" || return 1
  if [[ -n "$pid" ]]; then
    return 0
  fi
  return 1
}

write_pid_file() {
  local pid="$1"
  printf '%s\n' "$pid" > "$PID_FILE"
}

# The wrapper (setsid) may fork, so re-read the real pid from the process table.
refresh_pid_file() {
  local attempt
  local pid
  for attempt in 1 2 3 4 5 6 7 8 9 10; do
    pid="$(detect_running_pid)" || true
    if [[ -n "$pid" ]]; then
      write_pid_file "$pid"
      log "application pid: $pid"
      return 0
    fi
    sleep 1
  done
  log "WARNING: could not record the application pid"
}

start_app() {
  prepare_java
  if [[ ! -f "$INSTALLED_JAR" ]]; then
    die "installed jar not found: $INSTALLED_JAR"
  fi
  mkdir -p "$APP_DIR" "$CONFIG_DIR" "$LOG_DIR"

  log "starting application"
  log "  jar     : $INSTALLED_JAR"
  log "  profile : $SPRING_PROFILE"
  log "  config  : $CONFIG_DIR"
  log "  console : $CONSOLE_LOG"

  # A new session (setsid) keeps the JVM alive after the CI agent closes its shell.
  # The profile is passed as a command line argument (highest priority property source)
  # so it stays correct even if an application.yml shows up in the config directory.
  # shellcheck disable=SC2086  # JVM_OPTS must be word split on purpose
  (
    cd "$APP_DIR"
    if command -v setsid >/dev/null 2>&1; then
      setsid "$JAVA_CMD" $JVM_OPTS -jar "$INSTALLED_JAR" \
        --spring.profiles.active="$SPRING_PROFILE" \
        >> "$CONSOLE_LOG" 2>&1 < /dev/null &
    else
      nohup "$JAVA_CMD" $JVM_OPTS -jar "$INSTALLED_JAR" \
        --spring.profiles.active="$SPRING_PROFILE" \
        >> "$CONSOLE_LOG" 2>&1 < /dev/null &
    fi
    printf '%s\n' "$!" > "$PID_FILE"
  )

  refresh_pid_file
}

stop_app() {
  local pid=""
  pid="$(detect_running_pid || true)"
  if [[ -z "$pid" ]]; then
    log "application is not running"
    rm -f "$PID_FILE"
    return 0
  fi

  log "stopping application (pid ${pid})"
  kill "$pid" 2>/dev/null || true

  local deadline=$((SECONDS + STOP_TIMEOUT))
  while (( SECONDS < deadline )); do
    if [[ -z "$(detect_running_pid || true)" ]]; then
      log "application stopped gracefully"
      rm -f "$PID_FILE"
      return 0
    fi
    sleep 2
  done

  log "graceful shutdown timed out after ${STOP_TIMEOUT}s, sending SIGKILL"
  kill -9 "$pid" 2>/dev/null || true
  sleep 2
  rm -f "$PID_FILE"
}

# Prints "ok" when the application answers the health endpoint correctly, or a short
# description of what came back instead.
#
# The HTTP status alone is not a usable signal here: JeecgBoot answers HTTP 200 with
# "success":false when the captcha endpoint cannot reach Redis, and unknown paths are
# rendered as HTTP 200 JSON by JeecgBootExceptionHandler. Requiring "success":true
# proves both that the application is up and that Redis is reachable.
probe_health() {
  local url="$1"
  local response=""
  local status=""
  local body=""

  if ! command -v curl >/dev/null 2>&1; then
    # curl is missing: a plain TCP connect is the best we can do.
    if (exec 3<>"/dev/tcp/127.0.0.1/${SERVER_PORT}") 2>/dev/null; then
      printf 'ok (tcp connect only, curl is missing)'
    else
      printf 'tcp connect to 127.0.0.1:%s failed' "$SERVER_PORT"
    fi
    return 0
  fi

  response="$(curl -s -m 5 -w $'\n%{http_code}' "$url" 2>/dev/null || true)"
  status="${response##*$'\n'}"
  body="${response%$'\n'*}"

  if [[ "$status" == "200" && "$body" == *'"success":true'* ]]; then
    printf 'ok'
    return 0
  fi

  if [[ -z "$body" ]]; then
    printf 'HTTP %s (empty body)' "${status:-000}"
  else
    printf 'HTTP %s, body: %s' "${status:-000}" "${body:0:160}"
  fi
}

wait_until_healthy() {
  local deadline=$((SECONDS + HEALTH_CHECK_TIMEOUT))
  local detail=""
  log "waiting for health check: ${HEALTH_CHECK_URL} (timeout ${HEALTH_CHECK_TIMEOUT}s)"

  while (( SECONDS < deadline )); do
    if ! is_running; then
      log "process exited before it became healthy"
      return 1
    fi
    detail="$(probe_health "$HEALTH_CHECK_URL")"
    if [[ "$detail" == "ok"* ]]; then
      log "health check passed (${detail}, ${SECONDS}s elapsed since start)"
      return 0
    fi
    sleep "$HEALTH_CHECK_INTERVAL"
  done

  log "health check timed out after ${HEALTH_CHECK_TIMEOUT}s (last response: ${detail})"
  return 1
}

tail_console_log() {
  if [[ -f "$CONSOLE_LOG" ]]; then
    log "last 40 lines of ${CONSOLE_LOG}"
    tail -n 40 "$CONSOLE_LOG" || true
  fi
}

stat_size_bytes() {
  stat -c '%s' "$1" 2>/dev/null || stat -f '%z' "$1"
}

validate_jar() {
  local jar="$1"
  local size_bytes
  local magic
  if [[ ! -f "$jar" ]]; then
    die "artifact not found: $jar"
  fi
  size_bytes="$(stat_size_bytes "$jar")"
  if (( size_bytes < MIN_JAR_SIZE_MB * 1024 * 1024 )); then
    die "artifact is too small (${size_bytes} bytes), expected a Spring Boot fat jar: $jar"
  fi
  magic="$(head -c 4 "$jar")"
  if [[ "$magic" != $'PK\x03\x04' ]]; then
    die "artifact is not a jar/zip archive: $jar"
  fi
}

# Prints the newest jeecg-system-start*.jar found in the search roots.
find_new_jar() {
  if [[ -n "${JAR_PATH:-}" ]]; then
    printf '%s' "$JAR_PATH"
    return 0
  fi

  local search_roots=()
  local root
  local found
  local newest=""
  local newest_mtime=0
  local mtime

  search_roots+=("$PWD")
  search_roots+=("$INCOMING_DIR")
  search_roots+=("${HOME:-/root}/yunxiao")

  for root in "${search_roots[@]}"; do
    if [[ ! -d "$root" ]]; then
      continue
    fi
    while IFS= read -r found; do
      mtime="$(stat -c '%Y' "$found" 2>/dev/null || stat -f '%m' "$found")"
      if (( mtime > newest_mtime )); then
        newest="$found"
        newest_mtime="$mtime"
      fi
    done < <(
      find "$root" -maxdepth 8 \
        \( -name node_modules -o -name .git -o -name backup \) -prune -o \
        -type f -name 'jeecg-system-start*.jar' \
        -not -path "${APP_DIR}/*" -not -path "${BACKUP_DIR}/*" -print 2>/dev/null
    )
  done

  if [[ -z "$newest" ]]; then
    die "no jeecg-system-start*.jar found under: ${search_roots[*]} (set JAR_PATH to point at the artifact)"
  fi
  printf '%s' "$newest"
}

latest_backup_jar() {
  local marker="${BACKUP_DIR}/.latest"
  if [[ ! -f "$marker" ]]; then
    return 0
  fi
  local path
  path="$(tr -d '\r\n' < "$marker")"
  if [[ -n "$path" && -f "$path" ]]; then
    printf '%s' "$path"
  fi
}

backup_installed_jar() {
  if [[ ! -f "$INSTALLED_JAR" ]]; then
    return 0
  fi
  mkdir -p "$BACKUP_DIR"
  local stamp
  local target
  stamp="$(date '+%Y%m%d-%H%M%S')"
  target="${BACKUP_DIR}/jeecg-system-start-${stamp}.jar"
  cp -p "$INSTALLED_JAR" "$target"
  printf '%s\n' "$target" > "${BACKUP_DIR}/.latest"
  log "backed up the currently installed jar to ${target}"
}

prune_backups() {
  if [[ ! -d "$BACKUP_DIR" ]]; then
    return 0
  fi
  local total
  total="$(find "$BACKUP_DIR" -maxdepth 1 -type f -name 'jeecg-system-start-*.jar' | wc -l | tr -d ' ')"
  if (( total <= KEEP_BACKUPS )); then
    return 0
  fi
  local obsolete
  obsolete=$((total - KEEP_BACKUPS))
  log "removing ${obsolete} old backup(s), keeping the newest ${KEEP_BACKUPS}"
  # shellcheck disable=SC2012  # jar names are controlled by this script
  ls -1t "${BACKUP_DIR}"/jeecg-system-start-*.jar | tail -n "$obsolete" | while IFS= read -r old; do
    rm -f "$old"
  done
}

cli_health_url() {
  printf '%s' "$HEALTH_CHECK_URL"
}

cmd_deploy() {
  local new_jar
  local external_config="${CONFIG_DIR}/application-${SPRING_PROFILE}.yml"

  prepare_java
  mkdir -p "$APP_DIR" "$CONFIG_DIR" "$LOG_DIR" "$BACKUP_DIR"

  new_jar="$(find_new_jar)"
  validate_jar "$new_jar"
  log "artifact found: ${new_jar} ($(du -h "$new_jar" | cut -f1))"

  if [[ -f "$external_config" ]]; then
    log "external config in use: ${external_config}"
  else
    log "WARNING: ${external_config} does not exist, the jar will fall back to its built in configuration"
  fi

  if is_running; then
    backup_installed_jar
    stop_app
  else
    log "no running application detected"
    if [[ -f "$INSTALLED_JAR" ]]; then
      backup_installed_jar
    fi
  fi

  cp -f "$new_jar" "$INSTALLED_JAR"
  log "installed artifact as ${INSTALLED_JAR}"

  start_app

  if wait_until_healthy; then
    prune_backups
    log "deploy succeeded"
    return 0
  fi

  log "deploy failed, starting automatic rollback"
  tail_console_log
  if [[ -n "$(latest_backup_jar)" ]]; then
    cmd_rollback || die "rollback failed as well, manual intervention required"
    die "deploy failed, previous version restored"
  fi
  die "deploy failed and no backup is available for rollback (this was the first deploy)"
}

cmd_rollback() {
  local backup_jar
  local stamp
  local rolled_out

  backup_jar="$(latest_backup_jar)"
  if [[ -z "$backup_jar" ]]; then
    die "no backup available under ${BACKUP_DIR}, nothing to roll back to"
  fi

  log "rolling back to ${backup_jar}"
  stop_app

  mkdir -p "$BACKUP_DIR"
  if [[ -f "$INSTALLED_JAR" ]]; then
    stamp="$(date '+%Y%m%d-%H%M%S')"
    rolled_out="${BACKUP_DIR}/jeecg-system-start-${stamp}-rolled-out.jar"
    mv "$INSTALLED_JAR" "$rolled_out"
    printf '%s\n' "$rolled_out" > "${BACKUP_DIR}/.latest"
    log "current jar moved to ${rolled_out} (a second rollback switches back)"
  fi

  mv "$backup_jar" "$INSTALLED_JAR"
  start_app
  if wait_until_healthy; then
    log "rollback finished"
    return 0
  fi
  tail_console_log
  die "rollback started the service but it did not pass the health check"
}

cmd_start() {
  if is_running; then
    log "application is already running (pid $(detect_running_pid))"
    return 0
  fi
  start_app
  if wait_until_healthy; then
    log "application started"
    return 0
  fi
  tail_console_log
  die "application started but did not pass the health check"
}

cmd_status() {
  local pid=""
  printf 'app home       : %s\n' "$APP_HOME"
  printf 'installed jar  : %s\n' "$INSTALLED_JAR"
  printf 'external config: %s\n' "${CONFIG_DIR}/application-${SPRING_PROFILE}.yml"
  printf 'health url     : %s\n' "$(cli_health_url)"
  pid="$(detect_running_pid || true)"
  if [[ -n "$pid" ]]; then
    printf 'process        : running (pid %s)\n' "$pid"
    printf 'health check   : %s\n' "$(probe_health "$(cli_health_url)")"
  else
    printf 'process        : stopped\n'
  fi
  if [[ -n "$(latest_backup_jar)" ]]; then
    printf 'rollback to    : %s\n' "$(latest_backup_jar)"
  else
    printf 'rollback to    : (no backup yet)\n'
  fi
  if [[ -f "$CONSOLE_LOG" ]]; then
    printf 'console log    : %s\n' "$CONSOLE_LOG"
  fi
}

cmd_logs() {
  if [[ ! -f "$CONSOLE_LOG" ]]; then
    die "no console log at ${CONSOLE_LOG}"
  fi
  tail -n 200 -f "$CONSOLE_LOG"
}

main() {
  local action="${1:-deploy}"
  case "$action" in
    deploy)   cmd_deploy ;;
    start)    cmd_start ;;
    stop)     stop_app ;;
    restart)  stop_app; cmd_start ;;
    status)   cmd_status ;;
    rollback) cmd_rollback ;;
    logs)     cmd_logs ;;
    help|-h|--help) usage ;;
    *)        usage; die "unknown action: ${action}" ;;
  esac
}

main "$@"
