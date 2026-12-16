#!/usr/bin/env bash
# Opt-in SM_MVN adapter. Only for scripts/check-release.sh's disposable Linux copy.
set -euo pipefail
umask 077
reject() { printf '{"result":"rejected","code":"%s"}\n' "$1" >&2; exit "${2:-1}"; }

[[ $# == 4 && $1 == -B && $2 == -ntp && $3 == clean && $4 == verify ]] || reject ARGUMENTS
repo="$(cd -- "$(dirname -- "$0")/../.." && pwd -P)"
[[ "$(uname -s)" == Linux && "$(pwd -P)" != "$repo" && -f pom.xml &&
   ! -e .env && ! -e "$repo/.env" && ! -e target && ! -L target ]] || reject WORKSPACE
revision="$(git -C "$repo" rev-parse --verify HEAD 2>/dev/null)" || reject REVISION
dirty="$(git -C "$repo" status --porcelain 2>/dev/null)" || reject REVISION
[[ -z "$dirty" && "$revision" =~ ^[0-9a-f]{40}$ ]] || reject REVISION

nav=127.0.0.1:3307/skillmatch_test_nav
[[ ${SM_CI_DISPOSABLE_DB:-} == 1 && ${SKILLMATCH_DB_MODE:-} == demo &&
   ${SKILLMATCH_TEST_DB:-} == skillmatch_test_ci && ${SKILLMATCH_DB_USER:-} == skillmatch_ci &&
   ${SKILLMATCH_NAV_DB_TEST:-} == "$nav" &&
   ${SKILLMATCH_DB_URL:-} == "jdbc:mysql://$nav?sslMode=REQUIRED&characterEncoding=UTF-8" ]] || reject DATABASE
# The outer script checks the two independent passwords too. Do not echo them.
source "$repo/scripts/load-env.sh"
sm_check_passwords init >/dev/null 2>&1 || reject CREDENTIALS
[[ ${SKILLMATCH_LLM_ENABLED:-} == false && -z ${SKILLMATCH_LLM_API_KEY:-} &&
   ${SKILLMATCH_INTAKE_ENABLED:-false} == false ]] || reject EXTERNAL_IO
[[ ${SKILLMATCH_FX_TEST:-} == 1 && ${DISPLAY:-} =~ ^:[0-9]+(\.[0-9]+)?$ ]] || reject FX
xdpyinfo -display "$DISPLAY" >/dev/null 2>&1 || reject DISPLAY
[[ -z ${MAVEN_ARGS:-}${MAVEN_OPTS:-}${JAVA_TOOL_OPTIONS:-}${JDK_JAVA_OPTIONS:-}${_JAVA_OPTIONS:-} &&
   ! -e .mvn/maven.config && ! -e .mvn/jvm.config ]] || reject BUILD_OVERRIDES
[[ -n ${JAVA_HOME:-} && -x $JAVA_HOME/bin/jar && -x $JAVA_HOME/bin/javac &&
   -x $JAVA_HOME/bin/java ]] || reject JDK
export PATH="$JAVA_HOME/bin:$PATH" MAVEN_SKIP_RC=1
javac -version 2>&1 | grep -Eq '^javac 21(\.|$)' || reject JDK
java -version 2>&1 | grep -Eq 'version "21(\.|")' || reject JDK
mvn --version 2>&1 | grep -Eq 'Apache Maven 3\.9\.9([[:space:]]|$)' || reject MAVEN_VERSION

# No downloads and no raw Maven/JUnit output: both can contain sensitive settings.
# Preserve failure status, including nav seeding. The final clean removes seed XML.
SKILLMATCH_TEST_DB=skillmatch_test_nav mvn -o -B -ntp -DfailIfNoTests=true \
    -Dtest=BusinessTimeIntegrationTest clean test >/dev/null 2>&1 || reject NAV_SEED "$?"
marker="$(mktemp)" || reject MARKER
trap 'rm -f -- "$marker"' EXIT
mvn -o -DfailIfNoTests=true "$@" >/dev/null 2>&1 || reject MAVEN_VERIFY "$?"
python3 -I "$repo/scripts/ci/check_reports.py" linux-full "$marker" "$revision"
