#!/usr/bin/env bash
set -euo pipefail
umask 077
root=$(cd -- "$(dirname -- "$0")" && pwd)
work=$(mktemp -d "${TMPDIR:-/tmp}/skillmatch-protocol.XXXXXXXX")
# All private material belongs to this one mktemp directory, not the project.
trap 'rm -f -- "$work/ca.key" "$work/ca.pem" "$work/ca.srl" "$work/leaf.key" "$work/leaf.csr" "$work/leaf.pem" "$work/leaf.cnf" "$work/issuer.p12"; rmdir -- "$work"' EXIT
openssl req -x509 -newkey rsa:2048 -nodes -subj '/CN=Ephemeral SkillMatch Proof CA' \
  -addext 'basicConstraints=critical,CA:TRUE,pathlen:0' -addext 'keyUsage=critical,keyCertSign,cRLSign' \
  -days 1 -keyout "$work/ca.key" -out "$work/ca.pem" > /dev/null 2>&1
openssl req -new -newkey rsa:2048 -nodes -subj '/CN=127.0.0.1' \
  -keyout "$work/leaf.key" -out "$work/leaf.csr" > /dev/null 2>&1
printf '%s\n' 'subjectAltName=IP:127.0.0.1' 'basicConstraints=critical,CA:FALSE' \
  'keyUsage=critical,digitalSignature,keyEncipherment' 'extendedKeyUsage=serverAuth' > "$work/leaf.cnf"
openssl x509 -req -in "$work/leaf.csr" -CA "$work/ca.pem" -CAkey "$work/ca.key" \
  -CAcreateserial -days 1 -extfile "$work/leaf.cnf" -out "$work/leaf.pem" > /dev/null 2>&1
openssl verify -CAfile "$work/ca.pem" -verify_ip 127.0.0.1 "$work/leaf.pem"
openssl pkcs12 -export -in "$work/leaf.pem" -inkey "$work/leaf.key" -certfile "$work/ca.pem" \
  -name issuer -out "$work/issuer.p12" -passout pass:fixture-only
mvn -o -C -B -ntp -f "$root/pom.xml" "$@" -DfailIfNoTests=true -DskipTests=false -Dmaven.test.skip=false \
  "-Dproof.p12=$work/issuer.p12" "-Dproof.trust=$work/ca.pem" clean test
