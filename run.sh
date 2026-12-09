#!/usr/bin/env bash
# ============================================================
# SkillMatch 启动脚本(技术设计 12.5):
#   1) 把 .env 读取到当前进程环境(口令不出现在命令行,不写 ~/.bashrc);
#   2) JAVA_HOME 指向项目外便携 JDK(../tools/jdk-21);
#   3) MAVEN_USER_HOME 指向项目内 .m2(12.3 Maven 隔离,依赖不入 ~/.m2);
#   4) 优先用 Maven Wrapper(./mvnw);没有时回退 ../tools/maven。
# 先启动数据库(二选一):scripts/setup-db.sh init 或 docker compose up -d mysql
# ============================================================
set -euo pipefail
cd "$(dirname "$0")"
TOOLS="$(cd .. && pwd)/tools"

if [ ! -f .env ]; then
  echo "缺少 .env:先执行 cp .env.example .env 并填写口令" >&2
  exit 1
fi
set -a
# shellcheck disable=SC1091
. ./.env
set +a

if [ ! -d "$TOOLS/jdk-21" ]; then
  echo "未找到便携 JDK:$TOOLS/jdk-21" >&2
  echo "下载 JDK 21(Adoptium)解压到 tools/jdk-21,步骤见 README" >&2
  exit 1
fi
export JAVA_HOME="$TOOLS/jdk-21"
export MAVEN_USER_HOME="$PWD/.m2"

MVN="$PWD/mvnw"
if [ ! -x "$MVN" ]; then
  MVN="$TOOLS/maven/bin/mvn"
fi
if [ ! -x "$MVN" ]; then
  echo "未找到 Maven:缺少 ./mvnw 与 $TOOLS/maven,请按 README 准备" >&2
  exit 1
fi

echo "JAVA_HOME=$JAVA_HOME"
exec "$MVN" -Dmaven.repo.local=.m2/repository javafx:run