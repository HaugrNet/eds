#!/bin/bash
# Criterion 6 of R9-AUTHZ-1: a real stone (PostgreSQL, schema present, no accounts), started while its database
# is down; a MasterKey request without a claim code is sent every 100 ms from before the database is up.
set -u
jar="$1"; tag="$2"; dir=/tmp/eds-claim-gate; port=18181; mport=19191
pg=$(git rev-parse --show-toplevel)/accessories/test/postgres.sh
export EDS_CONTAINER_STORE=default EDS_IT_PG_NAME=eds-c6-pg EDS_IT_PG_PORT=55440
url="jdbc:postgresql://127.0.0.1:55440/eds_it"
stone() { env -u EDS_MASTERKEY_URL -u http_proxy -u https_proxy -u HTTP_PROXY -u HTTPS_PROXY EDS_DB_USERNAME=eds_it EDS_DB_PASSWORD=eds_it EDS_DB_RETRY_INTERVAL=10s \
    java -Deds.db.url="${url}" -Dquarkus.http.port=${port} -Dquarkus.management.port=${mport} -Dquarkus.http.host=127.0.0.1 -jar "${jar}" > "$1" 2>&1 & echo $!; }
"${pg}" start >/dev/null 2>&1 || { echo "postgres did not start"; exit 1; }
# 1. A first start makes the schema; the stone has no accounts.
s=$(stone "${dir}/${tag}-first.log"); for i in $(seq 1 120); do grep -q 'THIS STONE HAS NOT BEEN CLAIMED YET' "${dir}/${tag}-first.log" && break; sleep 0.5; done
kill "${s}"; wait "${s}" 2>/dev/null
grep -c 'THIS STONE HAS NOT BEEN CLAIMED YET' "${dir}/${tag}-first.log" | sed 's/^/first start, banners: /'
# 2. The database down, the stone started: it waits.
podman stop eds-c6-pg >/dev/null
s=$(stone "${dir}/${tag}.log"); for i in $(seq 1 120); do grep -q 'cannot be reached' "${dir}/${tag}.log" && break; sleep 0.5; done
grep -c 'cannot be reached' "${dir}/${tag}.log" | sed 's/^/second start, waiting lines: /'
# 3. The poller: the request which takes a stone over (a name, a passphrase, a secret of its own, no claim code).
body=$(printf '{"accountName":"attacker","credential":"%s","secret":"%s"}' "$(printf '%s' 'Xq7#vT2m!Lp9$Rz4&Kd8wNb3' | base64 -w0)" "$(head -c 32 /dev/urandom | base64 -w0)")
: > "${dir}/${tag}-poll.log"
( while :; do ( printf '%s %s\n' "$(date +%s.%N | cut -c1-14)" "$(curl -q --noproxy '*' -s -m 30 -o - -w ' http=%{http_code}' -X POST -H 'Content-Type: application/json' --data-binary "${body}" "http://127.0.0.1:${port}/api/v1/masterKey" | tr -d '\n' | cut -c1-200)" >> "${dir}/${tag}-poll.log" ) & sleep 0.1; done ) & p=$!
sleep 3
date +%s.%N | cut -c1-14 | sed 's/^/database started at: /'
podman start eds-c6-pg >/dev/null
# 4. Until the stone has started (the banner, or the line of a stone with accounts), at most 60 s; then 3 s more.
for i in $(seq 1 120); do grep -q 'THIS STONE HAS NOT BEEN CLAIMED YET\|The database is reachable' "${dir}/${tag}.log" && break; sleep 0.5; done
sleep 3; kill "${p}" 2>/dev/null; wait "${p}" 2>/dev/null; sleep 8
echo "requests sent: $(wc -l < "${dir}/${tag}-poll.log")"
echo "answers by returnCode:"; grep -o '"returnCode":[0-9]*' "${dir}/${tag}-poll.log" | sort | uniq -c
echo "answers which succeeded (returnCode 200):"; grep '"returnCode":200' "${dir}/${tag}-poll.log" | head -2 | cut -c1-230
echo "accounts in the database: $(podman exec eds-c6-pg psql -U eds_it -d eds_it -Atc 'select count(*) from eds_members')"
echo "masterkey rows: $(podman exec eds-c6-pg psql -U eds_it -d eds_it -Atc 'select count(*) from eds_masterkey')"
echo "banner in the second start: $(grep -c 'THIS STONE HAS NOT BEEN CLAIMED YET' "${dir}/${tag}.log")"
kill "${s}"; wait "${s}" 2>/dev/null; "${pg}" stop >/dev/null 2>&1
