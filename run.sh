#!/usr/bin/env bash
# ============================================================
# SkillMatch 启动脚本(技术设计 12.5):
#   1) 把 .env 读取到当前进程环境(口令不出现在命令行,不写 ~/.bashrc);
#   2) JAVA_HOME 指向项目外便携 JDK(../tools/jdk-21);
#   3) Maven:优先项目外便携版(../tools/maven,3.9.9),没有时回退 Maven Wrapper(./mvnw);
#      本地仓库用用户默认 ~/.m2(已预热;Maven Wrapper 备用口径,HANDOFF v1.5);
#   4) 数据库须已启动(本脚本不检测、不启动 MySQL):先执行 scripts/setup-db.sh init/start。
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

MVN="$TOOLS/maven/bin/mvn"
if [ ! -x "$MVN" ]; then
  MVN="$PWD/mvnw"
fi
if [ ! -x "$MVN" ]; then
  echo "未找到 Maven:缺少 ./mvnw 与 $TOOLS/maven,请按 README 准备" >&2
  exit 1
fi

echo "JAVA_HOME=$JAVA_HOME"
exec "$MVN" javafx:run