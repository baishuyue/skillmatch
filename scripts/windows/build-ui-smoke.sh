#!/usr/bin/env bash
# Build verified Windows-native JavaFX dependencies. Does not exercise Win32.
set -euo pipefail
cd "$(dirname "$0")/../.."
root=$PWD
revision=$(git rev-parse HEAD)
out=${1:-"$root/../SkillMatch-Win64-${revision:0:10}.zip"}
if [[ -n "${JAVA_HOME:-}" ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
javac -version | grep -Eq '^javac 21(\.|$)' || { echo 'Need JDK 21' >&2; exit 2; }
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
# Tracked production sources at an exact revision; do not copy .env, target or local test dumps.
git archive "$revision" pom.xml .mvn mvnw src/main scripts/windows docs/windows-ui-smoke.md | tar -xf - -C "$tmp"
(
  cd "$tmp"
  if [[ -n "${SM_MVN:-}" ]]; then mvn=("$SM_MVN"); else mvn=(sh ./mvnw); fi
  "${mvn[@]}" -B -ntp -Djavafx.platform=win -Dmaven.test.skip=true package
  jars=(target/*-shaded.jar)
  [[ ${#jars[@]} == 1 && -f "${jars[0]}" ]]
  mkdir classes
  javac --release 21 -encoding UTF-8 -cp "${jars[0]}" -d classes scripts/windows/UiSmoke.java
  jar --create --file target/check.jar -C classes .
)
python3 "$tmp/scripts/windows/bundle.py" "$tmp" "$revision" "$out"
