#!/usr/bin/env bash
# 仅供本机独立测试实例。复制到临时目录,让评估报告不再覆盖仓库里的历史快照。
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
check_sql_artifact() {
  "${JAVA_HOME:+$JAVA_HOME/bin/}java" "$root/scripts/ci/SqlArtifactCheck.java" \
    "$root/src/main/resources/sql" "$1"
}
# No .env, Maven, database, SQL execution or application class loading for this mode.
if (( $# )); then
  [[ $# == 2 && $1 == --check-sql-artifact ]] || { echo '用法：check-release.sh [--check-sql-artifact JAR]' >&2; exit 2; }
  check_sql_artifact "$2"
  exit
fi
cd "$root"
require_demo() {
  if [[ "${SKILLMATCH_DB_MODE:-demo}" != demo ]]; then
    echo "请在独立演示/测试环境验证，不得连接受管数据库。" >&2
    exit 1
  fi
}
require_demo
source scripts/load-env.sh
if [[ -f .env ]]; then sm_load_env .env; fi
require_demo
if [[ -n "${JAVA_HOME:-}" ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
command -v javac >/dev/null && command -v jar >/dev/null || { echo '请将 JDK 21 加入 PATH 或设置 JAVA_HOME。' >&2; exit 1; }
sm_check_passwords init
export SKILLMATCH_LLM_ENABLED=false
unset SKILLMATCH_LLM_API_KEY
bash scripts/test-launchers.sh

workspace="$(mktemp -d)"
stage=''
cleanup() {
  rm -rf -- "$workspace"
  if [[ -n "$stage" ]]; then rm -rf -- "$stage"; fi
}
trap cleanup EXIT
cp -R src scripts .mvn pom.xml .gitattributes .env.example mvnw mvnw.cmd run.sh run.bat "$workspace/"
mkdir -p "$workspace/db" "$workspace/docs/pipeline"
cp db/schema.sql db/seed.sql db/catalog-release.sql db/catalog-public.sql "$workspace/db/"
cd "$workspace"
bash scripts/sync-sql.sh
for path in db/init/{01-schema,02-seed}.sql src/main/resources/sql/{schema,seed}.sql; do
  cmp "$path" "$root/$path" || { echo "SQL 镜像已过期：请执行 bash scripts/sync-sql.sh。" >&2; exit 1; }
done
if [[ -n "${SM_MVN:-}" ]]; then
  "$SM_MVN" -B -ntp clean verify
else
  sh ./mvnw -B -ntp clean verify
fi
jars=(target/*-shaded.jar)
[[ "${#jars[@]}" == 1 && -f "${jars[0]}" ]]
check_sql_artifact "${jars[0]}"
jar tf "${jars[0]}" | tr -d '\r' > entries.txt
for entry in META-INF/MANIFEST.MF com/dgut/skillmatch/Launcher.class META-INF/services/java.sql.Driver sql/schema.sql css/app.css \
    com/dgut/skillmatch/server/CatalogServer.class com/dgut/skillmatch/server/CatalogBrowse.class \
    catalog/index.html catalog/app.css catalog/app.js; do
  grep -Fxq "$entry" entries.txt || { echo "缺少打包项：$entry" >&2; exit 1; }
done
if grep -Eq '(^|/)\.env($|\.)' entries.txt; then echo "制品中包含环境配置，停止。" >&2; exit 1; fi
# These are the named outputs of Ev01EvaluationTest, Ev02EvaluationTest and
# V4GateEvaluationTest. docs/pipeline starts empty in the disposable build.
reports=(eval-report.md eval-report-v2.md eval-report-v4.md)
for name in "${reports[@]}"; do
  path="docs/pipeline/$name"
  if [[ ! -f "$path" || -L "$path" || ! -s "$path" ]]; then
    echo "本次缺少有效评估报告：$name；未生成本轮交付目录。" >&2
    exit 1
  fi
done

release="$root/target/release"
mkdir -p -- "$release"
stage="$(mktemp -d "$release/.pending.XXXXXXXXXX")"
run="run-${stage##*.}"
bundle="$stage/$run"
mkdir -- "$bundle"
cp -- "${jars[0]}" "$bundle/"
for name in "${reports[@]}"; do cp -- "docs/pipeline/$name" "$bundle/"; done
if command -v sha256sum >/dev/null; then
  (cd "$bundle" && sha256sum -- "$(basename "${jars[0]}")" "${reports[@]}" > SHA256SUMS)
elif command -v shasum >/dev/null; then
  (cd "$bundle" && shasum -a 256 -- "$(basename "${jars[0]}")" "${reports[@]}" > SHA256SUMS)
else
  echo '缺少 SHA-256 校验工具；未生成本轮交付目录。' >&2
  exit 1
fi
# Sibling move on the same filesystem: consumers only open completed run-*.
[[ ! -e "$release/$run" && ! -L "$release/$run" ]]
mv -- "$bundle" "$release/"
echo "本轮交付目录：target/release/$run/"
