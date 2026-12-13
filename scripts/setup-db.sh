#!/usr/bin/env bash
# ============================================================
# SkillMatch 本地独立 MySQL 实例(本机部署唯一口径,技术设计附录 J.4)
# 红线(技术设计第 0 章):
#   - 只用本机已安装的 MySQL 二进制,不安装系统软件;
#   - 不启动/停止/修改 MySQL80、wampmysqld64 等系统服务,不碰它们的数据;
#   - 数据目录独立:../tools/mysql-data(属于本项目,清理即删该目录);
#   - 只监听 127.0.0.1:3307,不设开机自启;
#   - root 与应用口令只从 .env 读取,不写入任何脚本与文档。
# 用法(在 skillmatch/ 下执行):
#   scripts/setup-db.sh init    # 首次:初始化数据目录 + 建库建账号(幂等),完成后实例保持运行
#   scripts/setup-db.sh start   # 启动实例(后台)
#   scripts/setup-db.sh stop    # 停止实例
#   scripts/setup-db.sh status  # 端口监听检查
# 建表与种子数据由应用内 SchemaInitializer/DataSeeder 幂等完成,本脚本不执行外部 SQL。
# ============================================================
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LOG="$ROOT/../tools/mysqld-3307.log"
PORT=3307
source "$ROOT/scripts/load-env.sh"
case "${1:-}" in
  init) sm_load_env "$ROOT/.env"; sm_check_passwords init ;;
  stop) sm_load_env "$ROOT/.env" ;;
  status|start) ;;
  *) echo "用法:bash scripts/setup-db.sh {init|start|stop|status}" >&2; exit 2 ;;
esac
# 管理员、业务及模型配置均不传给后台 MySQL 服务。
export -n SKILLMATCH_DB_ROOT_PASSWORD SKILLMATCH_DB_PASSWORD SKILLMATCH_LLM_API_KEY
if ! command -v cygpath >/dev/null 2>&1; then
  echo '本地独立 MySQL 脚本仅支持 Windows Git Bash。其他平台可用 docker compose up -d --wait。' >&2
  exit 1
fi
mkdir -p "$(dirname "$LOG")"

# 数据目录:项目路径纯 ASCII 时放 ../tools/mysql-data(随项目走);
# 项目路径含中文时,MySQL 在 Windows 按 ANSI 代码页解析文件路径会截断(实测:
# ...\Desktop\测试\... → C:\Users\30828\Desktop\ + <主机名>.err 打不开而中止),
# 这时改放用户主目录 ~/skillmatch-mysql-data(纯 ASCII;清理即删该目录)。
if echo "$ROOT" | LC_ALL=C grep -q '[^ -~]'; then
  DATA="$HOME/skillmatch-mysql-data"
else
  DATA="$ROOT/../tools/mysql-data"
fi
mkdir -p "$DATA"
DATA_DOS="$(cygpath -w "$DATA")"
# 长路径仍含非 ASCII(如中文用户名)时,尝试 8.3 短名(目录已建,短名可查)
if echo "$DATA_DOS" | LC_ALL=C grep -q '[^ -~]'; then
  DATA_DOS="$(cygpath -d "$DATA" 2>/dev/null || true)"
fi
if [ -z "$DATA_DOS" ] || echo "$DATA_DOS" | LC_ALL=C grep -q '[^ -~]'; then
  echo "错误:数据目录路径含非 ASCII 字符且无 8.3 短名可用($DATA)" >&2
  echo "请把项目移到纯 ASCII 路径后重试" >&2
  exit 1
fi

# ---- 定位 mysqld / mysql / mysqladmin(不安装任何东西) ----
find_mysql_bin() {
  local tool="$1" candidate
  if command -v "$tool" >/dev/null 2>&1; then
    command -v "$tool"
    return 0
  fi
  for candidate in \
    "/c/Program Files/MySQL/MySQL Server 8.4/bin" \
    "/c/Program Files/MySQL/MySQL Server 8.0/bin" \
    /c/wamp64/bin/mysql/*/bin \
    /c/wamp*/bin/mysql/*/bin; do
    if [ -x "$candidate/$tool" ]; then
      echo "$candidate/$tool"
      return 0
    fi
  done
  echo "找不到 $tool:请确认本机已安装 MySQL(或把它所在目录加入 PATH)" >&2
  exit 1
}

MYSQLD="$(find_mysql_bin mysqld)"
MYSQL="$(find_mysql_bin mysql)"
MYSQLADMIN="$(find_mysql_bin mysqladmin)"
echo "使用 MySQL 二进制:$MYSQLD"

# 仅操作由本脚本显式写 PID 文件且确实占用本项目端口的进程。
# 拒绝接管同端口的其他 MySQL、Docker 或其他服务(旧实例须先在旧版停止)。
listener_pid() {
  netstat -ano -p tcp | awk -v port="$PORT" '$2 ~ (":" port "$") && $4 ~ /^LISTEN/ && !found {gsub(/[^0-9]/, "", $5); print $5; found=1}'
}

own_instance() {
  local pid
  [[ -s "$DATA/skillmatch.pid" ]] || return 1
  pid="$(tr -d '[:space:]' < "$DATA/skillmatch.pid")"
  [[ "$pid" =~ ^[0-9]+$ && "$pid" == "$1" ]]
}

wait_port() {
  local i pid
  for i in {1..60}; do
    pid="$(listener_pid)"
    if [[ -n "$pid" ]] && own_instance "$pid"; then
      return 0
    fi
    sleep 1
  done
  echo "等待本项目实例 $PORT 就绪超时;请查看 $LOG" >&2
  return 1
}

cmd_init() {
  local root_pw app_pw initial_password="$SKILLMATCH_DB_ROOT_PASSWORD"
  local pid
  pid="$(listener_pid)"
  if [[ -n "$pid" ]] && ! own_instance "$pid"; then
    echo "端口 $PORT 已被其他实例占用，拒绝初始化。" >&2
    exit 1
  fi
  if [ -d "$DATA/mysql" ]; then
    echo "数据目录已存在,跳过初始化($(cygpath -w "$DATA" 2>/dev/null || echo "$DATA"))"
  else
    initial_password=""
    echo "初始化独立数据目录(不使用系统服务的目录)…"
    mkdir -p "$DATA"
    "$MYSQLD" --no-defaults --initialize-insecure \
      --datadir="$DATA_DOS" \
      --character-set-server=utf8mb4 --collation-server=utf8mb4_0900_ai_ci
  fi
  cmd_start
  echo "配置 root 口令、建库、建应用账号…"
  # 仅将初始口令提供给本次 mysql 子进程。禁用反斜杠转义并加倍单引号。
  root_pw="$(printf '%s' "$SKILLMATCH_DB_ROOT_PASSWORD" | sed "s/'/''/g")"
  app_pw="$(printf '%s' "$SKILLMATCH_DB_PASSWORD" | sed "s/'/''/g")"
  MYSQL_PWD="$initial_password" "$MYSQL" --no-defaults -h 127.0.0.1 -P "$PORT" -u root <<SQL
SET SESSION sql_mode='NO_BACKSLASH_ESCAPES';
ALTER USER 'root'@'localhost' IDENTIFIED BY '$root_pw';
CREATE DATABASE IF NOT EXISTS skillmatch
  DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS skillmatch_test
  DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_0900_ai_ci;
CREATE USER IF NOT EXISTS 'skillmatch'@'localhost' IDENTIFIED BY '$app_pw';
ALTER USER 'skillmatch'@'localhost' IDENTIFIED BY '$app_pw';
CREATE USER IF NOT EXISTS 'skillmatch'@'%' IDENTIFIED BY '$app_pw';
ALTER USER 'skillmatch'@'%' IDENTIFIED BY '$app_pw';
GRANT ALL PRIVILEGES ON skillmatch.* TO 'skillmatch'@'localhost';
GRANT ALL PRIVILEGES ON skillmatch.* TO 'skillmatch'@'%';
GRANT ALL PRIVILEGES ON skillmatch_test.* TO 'skillmatch'@'localhost';
GRANT ALL PRIVILEGES ON skillmatch_test.* TO 'skillmatch'@'%';
FLUSH PRIVILEGES;
SQL
  echo "完成:库 skillmatch / skillmatch_test 与账号 skillmatch 已就绪(实例保持运行)"
}

cmd_start() {
  local pid
  pid="$(listener_pid)"
  if [[ -n "$pid" ]]; then
    if own_instance "$pid"; then
      echo "实例已在运行(127.0.0.1:$PORT)"
      return 0
    fi
    echo "端口 $PORT 非本项目实例，拒绝接管。" >&2
    exit 1
  fi
  if [[ ! -d "$DATA/mysql" ]]; then
    echo "尚未初始化，请先执行 bash scripts/setup-db.sh init。" >&2
    exit 1
  fi
  echo "启动独立实例(127.0.0.1:$PORT,数据目录 $(cygpath -w "$DATA" 2>/dev/null || echo "$DATA"))…"
  mkdir -p "$DATA"
  # 本项目只用传统协议，禁用 X 协议，避免与系统 MySQL 的 33060 冲突。
  nohup "$MYSQLD" --no-defaults \
    --datadir="$DATA_DOS" \
    --port="$PORT" --bind-address=127.0.0.1 --mysqlx=OFF --pid-file="$DATA_DOS\skillmatch.pid" \
    --character-set-server=utf8mb4 --collation-server=utf8mb4_0900_ai_ci \
    --console >"$LOG" 2>&1 &
  wait_port
  echo "已启动(日志:$LOG)"
}

cmd_stop() {
  local pid i
  pid="$(listener_pid)"
  if [[ -z "$pid" ]]; then echo "未运行"; return 0; fi
  if ! own_instance "$pid"; then
    echo "端口 $PORT 非本项目实例，拒绝关闭。" >&2
    exit 1
  fi
  MYSQL_PWD="${SKILLMATCH_DB_ROOT_PASSWORD:?}" "$MYSQLADMIN" --no-defaults -h 127.0.0.1 -P "$PORT" -u root shutdown
  for i in {1..20}; do
    if [[ ! -e "$DATA/skillmatch.pid" ]]; then echo "已停止"; return 0; fi
    sleep 1
  done
  echo "进程仍在清理，请等待后重试。" >&2
  return 1
}

cmd_status() {
  local pid
  pid="$(listener_pid)"
  if [[ -z "$pid" ]]; then
    echo "未运行"
  elif own_instance "$pid"; then
    echo "运行中:127.0.0.1:$PORT"
  else
    echo "端口 $PORT 已被其他实例占用。"
    return 1
  fi
}

case "${1:-}" in
  init) cmd_init ;;
  start) cmd_start ;;
  stop) cmd_stop ;;
  status) cmd_status ;;
esac
