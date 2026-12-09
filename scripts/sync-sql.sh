#!/usr/bin/env bash
# 将 db/schema.sql 与 db/seed.sql 派生为:
#   db/init/01-schema.sql、db/init/02-seed.sql —— 手工初始化与测试基座用(应用内 SchemaInitializer 幂等自启为主)
#   src/main/resources/sql/{schema,seed}.sql —— 应用内 SchemaInitializer 用
# 单一来源是 db/ 下两份文件;改了 db/ 之后必须重跑本脚本。
set -euo pipefail
cd "$(dirname "$0")/.."

mkdir -p db/init src/main/resources/sql

# 去掉建库/USE 语句(容器与连接 URL 已指定库)
{
  echo "-- SkillMatch 建表脚本(应用 SchemaInitializer 共用;手工初始化亦可用)"
  echo "-- 实例与 skillmatch 库由 scripts/setup-db.sh 与应用创建,本脚本只建表"
  echo "-- 由 scripts/sync-sql.sh 从 db/schema.sql 派生,请勿手改"
  echo
  sed -e '/^CREATE DATABASE IF NOT EXISTS skillmatch$/,+2d' \
      -e '/^USE skillmatch;$/d' \
      -e '/^SET NAMES utf8mb4;$/d' \
      db/schema.sql
} > db/init/01-schema.sql

{
  echo "-- SkillMatch 种子数据(应用 SchemaInitializer 共用;手工初始化亦可用)"
  echo "-- 由 scripts/sync-sql.sh 从 db/seed.sql 派生,请勿手改"
  echo
  sed -e '/^USE skillmatch;$/d' \
      -e '/^SET NAMES utf8mb4;$/d' \
      db/seed.sql
} > db/init/02-seed.sql

cp db/init/01-schema.sql src/main/resources/sql/schema.sql
cp db/init/02-seed.sql     src/main/resources/sql/seed.sql

echo "已生成 db/init/*.sql 与 src/main/resources/sql/*.sql"