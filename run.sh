#!/usr/bin/env bash
# ============================================================
# SkillMatch 启动脚本(技术设计 12.5;P8-B P1-1 回退链):
#   1) 把 .env 读取到当前进程环境(口令不出现在命令行,不写 ~/.bashrc);
#   2) JDK 21 查找回退链:tools/jdk-21 → JAVA_HOME → 系统 PATH 的 java;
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
  3. JDK 21,依次回退:tools/jdk-21 → JAVA_HOME → 系统 PATH 的 java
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

if [ ! -f .env ]; then
  echo "缺少 .env:先执行 cp .env.example .env 并填写口令" >&2
  exit 1
fi
set -a
# shellcheck disable=SC1091
. ./.env
set +a

# ---- JDK 21 回退链(P8-B P1-1):tools/jdk-21 → JAVA_HOME → 系统 java ----
JAVA_BIN=""
if [ -d "$TOOLS/jdk-21" ]; then
  export JAVA_HOME="$TOOLS/jdk-21"
  JAVA_BIN="$JAVA_HOME/bin/java"
elif [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA_BIN="$JAVA_HOME/bin/java"
  echo "回退到 \$JAVA_HOME 的 JDK:$JAVA_HOME"
elif command -v java >/dev/null 2>&1; then
  JAVA_BIN="$(command -v java)"
  # 由系统 java 反推其 JDK 根(同目录的上级),尽量让 JAVA_HOME 与实际运行的 JDK 一致
  RESOLVED="$(readlink -f "$JAVA_BIN" 2>/dev/null || true)"
  if [ -n "$RESOLVED" ] && [ -f "$RESOLVED" ]; then
    export JAVA_HOME="$(dirname "$(dirname "$RESOLVED")")"
  fi
  echo "回退到系统 PATH 的 java:$JAVA_BIN(JAVA_HOME=${JAVA_HOME:-未推导出,由 PATH 决定})"
else
  echo "未找到 JDK:依次尝试 $TOOLS/jdk-21、\$JAVA_HOME、PATH 里的 java 均失败" >&2
  echo "请安装 JDK 21,或解压便携版到 ../tools/jdk-21(步骤见 README)" >&2
  exit 1
fi

echo "JAVA_HOME=${JAVA_HOME:-<未设置>}"
JAVA_VERSION_LINE="$("$JAVA_BIN" -version 2>&1 | head -n 1 || true)"
if [ -z "$JAVA_VERSION_LINE" ]; then
  echo "警告:无法执行 $JAVA_BIN -version,请检查 JDK 是否完整" >&2
else
  echo "JDK:$JAVA_VERSION_LINE"
  case "$JAVA_VERSION_LINE" in
    *'"21.'*) : ;;
    *) echo "警告:检测到的不是 JDK 21,本项目按 Java 21 编译,可能编译失败或行为异常" >&2 ;;
  esac
fi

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