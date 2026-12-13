#!/usr/bin/env bash
# 黑盒测试:不连接实际数据库、不启动 JavaFX,也不读取开发者的 .env。
set -euo pipefail
base="$(cd "$(dirname "$0")/.." && pwd)"
test_root="$(mktemp -d)"
trap 'rm -rf -- "$test_root"' EXIT
app="$test_root/app copy"
mkdir -p "$app/scripts" "$test_root/tools/jdk-21/bin" "$test_root/valid/bin" "$test_root/bin"
cp "$base/run.sh" "$app/"
cp "$base/scripts/"{load-env,setup-db}.sh "$app/scripts/"
cd "$app"
bash run.sh --help >/dev/null
if bash run.sh --unknown >/dev/null 2>&1; then exit 1; fi
if bash run.sh >/dev/null 2>&1; then exit 1; fi
cp "$base/.env.example" .env
if bash run.sh >/dev/null 2>&1; then exit 1; fi

# 便携版故意损坏,应回退到完整的 JAVA_HOME。测试值覆盖 CRLF、&、=、$ 及最后一行无换行。
export JAVA_HOME="$test_root/valid"
printf '%s\n' '#!/bin/sh' 'echo "javac 21.0.9"' > "$JAVA_HOME/bin/javac"
printf '%s\n' '#!/bin/sh' 'echo "openjdk version \"21.0.9\"" >&2' > "$JAVA_HOME/bin/java"
chmod +x "$JAVA_HOME/bin/"*
printf '%s\r\n' 'SKILLMATCH_DB_PASSWORD=p=p&d$0' 'SKILLMATCH_DB_ROOT_PASSWORD=not-for-client' > .env
printf '%s' 'SKILLMATCH_DB_URL=jdbc:mysql://127.0.0.1:3307/skillmatch?x=1&y=2' >> .env
cat > mvnw <<'MVN'
set -eu
[ "$1" = javafx:run ]
[ -z "${SKILLMATCH_DB_ROOT_PASSWORD+x}" ]
[ "$SKILLMATCH_DB_PASSWORD" = 'p=p&d$0' ]
[ "$SKILLMATCH_DB_URL" = 'jdbc:mysql://127.0.0.1:3307/skillmatch?x=1&y=2' ]
echo ready
MVN
log="$(bash run.sh)"
[[ "$log" == *ready && "$log" != *'p=p'* ]]
printf '\n%s\n' 'NOT_A_SETTING=unexpected' >> .env
if bash run.sh >/dev/null 2>&1; then exit 1; fi

# Windows 工具桩:端口有监听、PID 不一致时,init/start/stop 均不得执行 MySQL 命令。
export PATH="$test_root/bin:$PATH" HOME="$test_root"
printf '%s\n' '#!/bin/sh' 'echo "$2"' > "$test_root/bin/cygpath"
printf '%s\n' '#!/bin/sh' 'echo "TCP  127.0.0.1:3307  0.0.0.0:0  LISTENING  987"' > "$test_root/bin/netstat"
for bin in mysql mysqladmin mysqld; do
  printf '%s\n' '#!/bin/sh' 'touch "$HOME/invoked"; exit 1' > "$test_root/bin/$bin"
done
chmod +x "$test_root/bin/"*
printf '%s\n' 'SKILLMATCH_DB_PASSWORD=example-app' 'SKILLMATCH_DB_ROOT_PASSWORD=example-root' > .env
for op in init start stop; do
  if bash scripts/setup-db.sh "$op" >out 2>&1; then exit 1; fi
  grep -q '3307' out
  [[ ! -e "$HOME/invoked" ]]
done
echo "启动脚本回归通过（模拟 JDK、Maven 和 Windows 服务工具）。"
