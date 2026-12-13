#!/usr/bin/env bash
# ============================================================
# SkillMatch 启动脚本(技术设计 12.5;P8-B P1-1 回退链):
#   1) 把 .env 读取到当前进程环境(口令不出现在命令行,不写 ~/.bashrc);
#   2) JDK 21 查找回退链:tools/jdk-21 → JAVA_HOME → 系统 PATH 的 javac;
#   3) Maven 查找回退链(均经 sh 调用,不要求可执行位,D-08):tools/maven(便携 3.9.9)→ ./mvnw;
#   4) 数据库须已启动(本脚本不检测、不启动 MySQL):先执行 scripts/setup-db.sh start。
# 用法:bash run.sh [--help|-h]
# ============================================================
set -euo pipefail
cd "$(dirname "$0")"
TOOLS="$(cd .. && pwd)/tools"

usage() {
  cat <<'EOF'
SkillMatch 启动脚本(等价 mvn javafx:run,自动寻找 JDK 与 Maven)

用法:
  bash run.sh            启动 JavaFX 客户端(需数据库已启动)
  bash run.sh --help     显示本帮助(等价 -h)

前置条件:
  1. .env 就位:cp .env.example .env 并填写口令
  2. MySQL 已启动(127.0.0.1:3307):bash scripts/setup-db.sh start
  3. JDK 21,依次回退:tools/jdk-21 → JAVA_HOME → 系统 PATH 的 javac
  4. Maven,依次回退:sh tools/maven/bin/mvn → sh ./mvnw(均无需可执行位,D-08)
EOF
}

case "${1-}" in
  --help|-h)
    usage
    exit 0
    ;;
  "")
    : ;;
  *)
    echo "未知参数:$1(仅支持 --help / -h)" >&2
    usage >&2
    exit 2
    ;;
esac

source ./scripts/load-env.sh
sm_load_env .env
sm_check_passwords
# 数据库管理员配置只供建库与集成测试使用,不交给 Maven/JavaFX 客户端。
unset SKILLMATCH_DB_ROOT_PASSWORD

# ---- 依次验证便携版、JAVA_HOME 和 PATH,跳过残缺的 JDK、JRE 及旧版编译器 ----
find_jdk21() {
  local home="$1" version compiler
  [[ -n "$home" && -x "$home/bin/java" && -x "$home/bin/javac" ]] || return 1
  version="$("$home/bin/java" -version 2>&1)" || return 1
  compiler="$("$home/bin/javac" -version 2>&1)" || return 1
  local java_re='version[[:space:]]+"21([.]|")'
  [[ "$version" =~ $java_re && "$compiler" =~ javac[[:space:]]21([.]|$) ]] || return 1
  export JAVA_HOME="$home"
}

if ! find_jdk21 "$TOOLS/jdk-21" && ! find_jdk21 "${JAVA_HOME:-}"; then
  javac_path="$(command -v javac || true)"
  if [[ -n "$javac_path" ]]; then
    javac_path="$(readlink -f "$javac_path" 2>/dev/null || printf '%s' "$javac_path")"
  fi
  if [[ -z "$javac_path" ]] || ! find_jdk21 "$(dirname "$(dirname "$javac_path")")"; then
    echo '未找到完整 JDK 21；请设置 JAVA_HOME（须同时含 java 与 javac）。' >&2
    exit 1
  fi
fi
echo "JAVA_HOME=$JAVA_HOME"

# ---- Maven 回退链(D-08:两支都经 sh 调用,不要求可执行位)----
MVN_CMD=()
if [ -f "$TOOLS/maven/bin/mvn" ]; then
  # 仓库内脚本通常无执行位(git 模式 100644),直接 exec 会 Permission denied:
  # 统一经 sh 调用,-f 判存在即可(D-08)。
  MVN_CMD=(sh "$TOOLS/maven/bin/mvn")
elif [ -f "$PWD/mvnw" ]; then
  MVN_CMD=(sh "$PWD/mvnw")
  echo "回退到 Maven Wrapper:sh ./mvnw(未找到便携版 $TOOLS/maven)"
else
  echo "未找到 Maven:缺少 $TOOLS/maven 与 ./mvnw,请按 README 准备" >&2
  exit 1
fi

exec "${MVN_CMD[@]}" javafx:run
