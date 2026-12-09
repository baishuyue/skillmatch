#!/usr/bin/env bash
# ============================================================
# SkillMatch 本地独立 MySQL 实例(笔记本方案;Docker 方案见 docker-compose.yml,二选一)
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

load_env() {
  if [ ! -f "$ROOT/.env" ]; then
    echo "缺少 .env:先执行 cp .env.example .env 并填写两个口令" >&2
    exit 1
  fi
  set -a
  # shellcheck disable=SC1091
  . "$ROOT/.env"
  set +a
}

port_listening() {
  netstat -an | grep ":$PORT " | grep -q LISTEN
}

wait_port() {
  local i
  for i in $(seq 1 60); do
    if port_listening; then
      return 0
    fi
    sleep 1
  done
  echo "等待端口 $PORT 就绪超时;请查看 $LOG" >&2
  return 1
}

# root 连接参数:优先无口令(刚 initialize-insecure),失败再用 .env 的 root 口令
root_args() {
  if "$MYSQL" --no-defaults -h 127.0.0.1 -P "$PORT" -u root -e "SELECT 1" >/dev/null 2>&1; then
    ROOT_ARGS=(-u root)
  else
    load_env
    if "$MYSQL" --no-defaults -h 127.0.0.1 -P "$PORT" -u root \
        -p"${SKILLMATCH_DB_ROOT_PASSWORD:?}" -e "SELECT 1" >/dev/null 2>&1; then
      ROOT_ARGS=(-u root -p"$SKILLMATCH_DB_ROOT_PASSWORD")
    else
      echo "root 无法登录:检查 .env 的 SKILLMATCH_DB_ROOT_PASSWORD 是否与实例一致" >&2
      exit 1
    fi
  fi
}

cmd_init() {
  if [ -d "$DATA/mysql" ]; then
    echo "数据目录已存在,跳过初始化($(cygpath -w "$DATA" 2>/dev/null || echo "$DATA"))"
  else
    echo "初始化独立数据目录(不使用系统服务的目录)…"
    mkdir -p "$DATA"
    "$MYSQLD" --no-defaults --initialize-insecure \
      --datadir="$DATA_DOS" \
      --character-set-server=utf8mb4 --collation-server=utf8mb4_0900_ai_ci
  fi
  cmd_start
  echo "配置 root 口令、建库、建应用账号…"
  load_env
  ROOT_PW="${SKILLMATCH_DB_ROOT_PASSWORD:?请在 .env 设置 SKILLMATCH_DB_ROOT_PASSWORD}"
  APP_PW="${SKILLMATCH_DB_PASSWORD:?请在 .env 设置 SKILLMATCH_DB_PASSWORD}"
  root_args
  "$MYSQL" --no-defaults -h 127.0.0.1 -P "$PORT" "${ROOT_ARGS[@]}" <<SQL
ALTER USER 'root'@'localhost' IDENTIFIED BY '$ROOT_PW';
CREATE DATABASE IF NOT EXISTS skillmatch
  DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS skillmatch_test
  DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_0900_ai_ci;
CREATE USER IF NOT EXISTS 'skillmatch'@'localhost' IDENTIFIED BY '$APP_PW';
ALTER USER 'skillmatch'@'localhost' IDENTIFIED BY '$APP_PW';
CREATE USER IF NOT EXISTS 'skillmatch'@'%' IDENTIFIED BY '$APP_PW';
ALTER USER 'skillmatch'@'%' IDENTIFIED BY '$APP_PW';
GRANT ALL PRIVILEGES ON skillmatch.* TO 'skillmatch'@'localhost';
GRANT ALL PRIVILEGES ON skillmatch.* TO 'skillmatch'@'%';
GRANT ALL PRIVILEGES ON skillmatch_test.* TO 'skillmatch'@'localhost';
GRANT ALL PRIVILEGES ON skillmatch_test.* TO 'skillmatch'@'%';
FLUSH PRIVILEGES;
SQL
  echo "完成:库 skillmatch / skillmatch_test 与账号 skillmatch 已就绪(实例保持运行)"
}

cmd_start() {
  if port_listening; then
    echo "实例已在运行(127.0.0.1:$PORT)"
    return 0
  fi
  echo "启动独立实例(127.0.0.1:$PORT,数据目录 $(cygpath -w "$DATA" 2>/dev/null || echo "$DATA"))…"
  mkdir -p "$DATA"
  # --mysqlx-bind-address:X 协议(33060)同样只听回环,满足"一切监听 127.0.0.1"红线
  nohup "$MYSQLD" --no-defaults \
    --datadir="$DATA_DOS" \
    --port="$PORT" --bind-address=127.0.0.1 --mysqlx-bind-address=127.0.0.1 \
    --character-set-server=utf8mb4 --collation-server=utf8mb4_0900_ai_ci \
    --console >"$LOG" 2>&1 &
  wait_port
  echo "已启动(日志:$LOG)"
}

cmd_stop() {
  load_env
  ROOT_PW="${SKILLMATCH_DB_ROOT_PASSWORD:?}"
  "$MYSQLADMIN" --no-defaults -h 127.0.0.1 -P "$PORT" -u root -p"$ROOT_PW" shutdown
  # Windows 下 shutdown 返回后文件锁可能尚未释放(实测 <1s),
  # 立即重启会因 ibdata1 不可写而中止 → 等待 mysqld 进程完全退出
  local i
  for i in $(seq 1 15); do
    if ! tasklist //FI "IMAGENAME eq mysqld.exe" 2>/dev/null | grep -qi mysqld; then
      break
    fi
    sleep 1
  done
  echo "已停止"
}

cmd_status() {
  if port_listening; then
    echo "运行中:127.0.0.1:$PORT"
    netstat -an | grep ":$PORT " || true
  else
    echo "未运行"
  fi
}

case "${1:-}" in
  init) cmd_init ;;
  start) cmd_start ;;
  stop) cmd_stop ;;
  status) cmd_status ;;
  *) echo "用法:scripts/setup-db.sh {init|start|stop|status}" >&2; exit 2 ;;
esac