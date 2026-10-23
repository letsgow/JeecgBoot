#!/usr/bin/env bash
#
# One time preparation of the deploy host (run once per ECS instance, as root).
#
#   1. create the runtime directory layout
#   2. verify JDK 17+ is available
#   3. install deploy/deploy.sh and the external production config template
#
# Optional. The current pipeline runs deploy/deploy.sh straight out of the
# uploaded artifact and the production configuration ships inside the jar, so
# this script is only needed when you want the script installed on the server
# (and deploy.sh creates its own runtime directories anyway).
#
# Usage:
#   sudo bash deploy/ecs-init.sh                        # scripts already next to this file
#   sudo bash ecs-init.sh --from /tmp/jeecg-deploy      # copy from another directory
#
set -euo pipefail

APP_HOME="${APP_HOME:-/var/www/jeecg-boot}"
APP_DIR="${APP_HOME}/app"
# Spring Boot reads <working directory>/config/ with the highest priority among
# file locations, and the process runs with app/ as its working directory.
CONFIG_DIR="${APP_DIR}/config"
LOG_DIR="${APP_HOME}/logs"
DEPLOY_DIR="${APP_HOME}/deploy"

SOURCE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

while (( $# > 0 )); do
  case "$1" in
    --from)
      SOURCE_DIR="${2:-}"
      shift 2
      ;;
    -h|--help)
      sed -n '3,12p' "$0" | sed 's/^# \{0,1\}//'
      exit 0
      ;;
    *)
      printf 'unknown argument: %s\n' "$1" >&2
      exit 1
      ;;
  esac
done

log() {
  printf '[%s] %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$*"
}

log "preparing ${APP_HOME}"
mkdir -p "$APP_DIR/backup" "$CONFIG_DIR" "$LOG_DIR" "$DEPLOY_DIR" \
         "${APP_HOME}/upload" "${APP_HOME}/webapp" "${APP_HOME}/incoming"

if [[ -f "${SOURCE_DIR}/deploy.sh" ]]; then
  cp -f "${SOURCE_DIR}/deploy.sh" "${DEPLOY_DIR}/deploy.sh"
  chmod 755 "${DEPLOY_DIR}/deploy.sh"
  log "installed ${DEPLOY_DIR}/deploy.sh"
else
  log "WARNING: ${SOURCE_DIR}/deploy.sh not found, skipping"
fi

CONFIG_FILE="${CONFIG_DIR}/application-prod.yml"
if [[ -f "$CONFIG_FILE" ]]; then
  log "keeping the existing ${CONFIG_FILE}"
elif [[ -f "${SOURCE_DIR}/config/application-prod.yml.example" ]]; then
  cp -f "${SOURCE_DIR}/config/application-prod.yml.example" "$CONFIG_FILE"
  chmod 600 "$CONFIG_FILE"
  log "created ${CONFIG_FILE} from the template, remember to replace every FILL_ME value"
else
  log "WARNING: config/application-prod.yml.example not found, skipping"
fi

JAVA_BIN_PATH=""
if [[ -n "${JAVA_BIN:-}" && -x "${JAVA_BIN}" ]]; then
  JAVA_BIN_PATH="${JAVA_BIN}"
elif [[ -n "${JAVA_HOME:-}" && -x "${JAVA_HOME}/bin/java" ]]; then
  JAVA_BIN_PATH="${JAVA_HOME}/bin/java"
else
  JAVA_BIN_PATH="$(command -v java || true)"
fi

if [[ -z "$JAVA_BIN_PATH" ]]; then
  log "ERROR: no java found. Install JDK 17 first, for example:"
  log "  Alibaba Cloud Linux / Anolis : sudo yum install -y java-17-openjdk-headless"
  log "  Ubuntu / Debian             : sudo apt-get install -y openjdk-17-jre-headless"
  exit 1
fi

# "|| true" keeps pipefail from aborting the script before the checks below run.
VERSION_LINE="$("$JAVA_BIN_PATH" -version 2>&1 | head -n 1 || true)"
MAJOR="$(printf '%s' "$VERSION_LINE" | sed -n 's/.*version "\([0-9][0-9]*\).*/\1/p')"
if [[ -z "$MAJOR" ]] || (( MAJOR < 17 )); then
  log "ERROR: JDK 17+ required, found: ${VERSION_LINE}"
  exit 1
fi
log "java runtime: ${VERSION_LINE} (${JAVA_BIN_PATH})"

log "done. next steps:"
log "  1. fill in ${CONFIG_FILE} (replace every FILL_ME)"
log "  2. make sure port 5090 is not blocked by the security group if you expose it"
log "  3. run the pipeline, it will execute ${DEPLOY_DIR}/deploy.sh"
