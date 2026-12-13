#!/usr/bin/env bash
# .env 是数据,不是 shell 脚本。只接受 SKILLMATCH_* 变量,保留值中的 =、&、$ 和空格。
# 用法:source scripts/load-env.sh; sm_load_env .env
sm_load_env() {
  local file="$1" line key n=0
  if [[ ! -r "$file" ]]; then
    echo "缺少可读 .env：请先从 .env.example 复制并填写配置。" >&2
    return 1
  fi
  while IFS= read -r line || [[ -n "$line" ]]; do
    n=$((n+1))
    line="${line%$'\r'}"
    if [[ "$n" == 1 ]]; then line="${line#$'\xef\xbb\xbf'}"; fi
    if [[ "$line" =~ ^[[:space:]]*(#|$) ]]; then continue; fi
    key="${line%%=*}"
    if [[ "$line" != *=* || ! "$key" =~ ^SKILLMATCH_[A-Z0-9_]+$ ]]; then
      echo ".env 第 $n 行不是 SKILLMATCH_名称=值；不会执行或回显该行。" >&2
      return 1
    fi
    export "$key=${line#*=}"
  done < "$file"
}

sm_check_passwords() {
  if [[ -z "${SKILLMATCH_DB_PASSWORD:-}" || "$SKILLMATCH_DB_PASSWORD" == change-me-app-password ]]; then
    echo '请先填写 SKILLMATCH_DB_PASSWORD，不能使用样例值。' >&2
    return 1
  fi
  if [[ "${1:-}" == init ]]; then
    if [[ -z "${SKILLMATCH_DB_ROOT_PASSWORD:-}" || "$SKILLMATCH_DB_ROOT_PASSWORD" == change-me-root-password \
       || "$SKILLMATCH_DB_PASSWORD" == "$SKILLMATCH_DB_ROOT_PASSWORD" ]]; then
      echo '请填写独立的 SKILLMATCH_DB_ROOT_PASSWORD，不能使用样例值。' >&2
      return 1
    fi
  fi
}
