#!/bin/bash
# ==============================================================================
# flow-gate.sh - Rune and Tolk against a real stone, for the gate of ./eds.sh build --test
# ------------------------------------------------------------------------------
# Runs the two scripts of Rune which put its own modules and the Tolk binary against a
# running stone, as several people in the same chambers: scripts/flow/flow.ts (Rune alone)
# and scripts/flow/together.ts (Rune and Tolk). Each wants a stone without its accounts,
# so each gets a new test stone: a new JVM with a new in-memory database, on 127.0.0.1 and
# ports which the kernel gave, with the test MasterKey of the repository. It builds
# nothing of the stone; it needs what ./eds.sh build --test has made.
#
#   accessories/test/flow-gate.sh --tolk FILE [--jar FILE]
#
#   --tolk FILE  the Tolk binary of this computer, e.g. eds-cli/target/dist/tolk-2.0-SNAPSHOT-linux-amd64
#                (./eds.sh passes it)
#   --jar FILE   the stone's JAR, with Rune (eds-quarkus/target/eds-rune.jar)
#
# It needs java and curl, Node 24 or later (eds-quarkus/.quinoa/node/node, which the build of
# Rune makes, or a node of the PATH of that version), and the node_modules and the generated
# client of Rune (src/api), which the Maven build makes. No Maven, no Go, no container, no network.
#
# Every EDS_* and QUARKUS_* variable of the caller is taken away from the stone and from
# node, so that a PostgreSQL URL or a TLS setting of the caller can't change the test.
# The script exports nothing. A stone is stopped when the script ends, by an interrupt too;
# a stone which the script does not get to stop (the script is killed) stops itself after
# 20 minutes. ./eds.sh stops the script when it is stopped itself (INT, TERM, HUP). The PID of every process it starts is in the work folder, which is kept, and
# named, when the step fails, and removed when it passes.
#
# After them it runs `tolk monitor` without a terminal and wants exit code 2 and the words `tolk status` (T7).
#
# Exit: 0 both scripts passed, 1 a stone did not start or a check failed, 2 NOT RUN (a
# prerequisite is missing; the message says what to build). The last line of the output on
# exit 0 is: flow N checks, together M checks
#
# Settings for the tests of this script only, in the environment:
#   FLOW_GATE_PORTS       "port management-port" for the first attempt to start a stone
#   FLOW_GATE_STONE_LIMIT seconds until a stone stops itself, if the script can't stop it (1200)
#   FLOW_GATE_NODE        the node to use, if it is Node 24 or later
# ==============================================================================
set -euo pipefail

here="$(cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")" && pwd)"
root="$(cd "${here}/../.." && pwd)"
webui="${root}/eds-quarkus/src/main/webui"
jar="${root}/eds-quarkus/target/eds-rune.jar"
tolk=""
node=""
work=""
keep=true
stonePid="" stoneWatch="" nodePid="" nodeWatch=""
port="" mport=""
readonly NODE_LIMIT=600
readonly TERM_WAIT=45
readonly READY_LIMIT=180
readonly VITE_LIMIT=300

# ------------------------------------------------------------------------------
# Ending: nothing is left running, whatever ends the script
# ------------------------------------------------------------------------------
function isRunning() {
    local pid
    for pid in $(jobs -rp); do
        [[ "${pid}" == "${1}" ]] && return 0
    done
    return 1
}

# TERM, up to 45 s for the graceful end of the stone (quarkus.shutdown.timeout is 30 s), then KILL. The
# PID is only killed while the job table of this shell says that it is ours and running.
function stopPid() {
    local pid="${1}" rounds=0
    isRunning "${pid}" || { wait "${pid}" 2> /dev/null || true; return 0; }
    kill -TERM "${pid}" 2> /dev/null || true
    while [[ ${rounds} -lt $((TERM_WAIT * 2)) ]] && isRunning "${pid}"; do
        sleep 0.5
        rounds=$((rounds + 1))
    done
    if isRunning "${pid}"; then
        kill -KILL "${pid}" 2> /dev/null || true
    fi
    wait "${pid}" 2> /dev/null || true
}

function stopWatch() {
    if [[ -n "${1}" ]]; then
        kill -TERM "${1}" 2> /dev/null || true
        wait "${1}" 2> /dev/null || true
    fi
}

function stopNode() {
    stopWatch "${nodeWatch}"
    nodeWatch=""
    if [[ -n "${nodePid}" ]]; then
        stopPid "${nodePid}"
        nodePid=""
    fi
}

function stopStone() {
    stopWatch "${stoneWatch}"
    stoneWatch=""
    if [[ -n "${stonePid}" ]]; then
        stopPid "${stonePid}"
        stonePid=""
    fi
}

# Run once at the end, whatever the end; a second call does nothing more.
function cleanup() {
    local status=$?
    trap - EXIT
    stopNode
    stopStone
    if [[ -n "${work}" ]]; then
        if [[ "${keep}" == true ]]; then
            echo "flow-gate: the logs and the PIDs are kept in ${work}" >&2
        else
            rm -rf "${work}"
        fi
    fi
    exit "${status}"
}

trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
trap 'exit 129' HUP

function notRun() {
    echo "flow-gate: NOT RUN: ${1}" >&2
    exit 2
}

function failed() {
    echo "flow-gate: FAILED: ${1}" >&2
    if [[ -n "${2:-}" && -f "${2}" ]]; then
        echo "flow-gate: the last lines of ${2}:" >&2
        tail -n 25 "${2}" | sed 's/^/    | /' >&2
    fi
    exit 1
}

# A job which, after the limit in seconds, ends the process with TERM and, if it is still there, with KILL.
# It is the stop of a process whose script was killed; the script stops it itself otherwise. A number which
# another process has taken since is left alone: the start time of the process is compared. It sets watchPid.
watchPid=""
function watch() {
    (
        child=""
        mark="$(ps -o lstart= -p "${1}" 2> /dev/null || true)"
        trap '[[ -n "${child}" ]] && kill "${child}" 2> /dev/null; exit 0' TERM
        sleep "${2}" & child=$!
        wait "${child}" || true
        [[ -n "${mark}" && "$(ps -o lstart= -p "${1}" 2> /dev/null || true)" == "${mark}" ]] && kill -TERM "${1}" 2> /dev/null
        sleep "${TERM_WAIT}" & child=$!
        wait "${child}" || true
        [[ -n "${mark}" && "$(ps -o lstart= -p "${1}" 2> /dev/null || true)" == "${mark}" ]] && kill -KILL "${1}" 2> /dev/null
        exit 0
    ) > /dev/null 2>&1 &
    watchPid=$!
}

# ------------------------------------------------------------------------------
# What it needs
# ------------------------------------------------------------------------------
while [[ $# -gt 0 ]]; do
    case "${1}" in
        --tolk) [[ $# -ge 2 ]] || notRun "--tolk needs a file"; tolk="${2}"; shift 2 ;;
        --jar) [[ $# -ge 2 ]] || notRun "--jar needs a file"; jar="${2}"; shift 2 ;;
        *) notRun "unknown option ${1}; see the header of ${0}" ;;
    esac
done

function pickNode() {
    local candidate version major
    for candidate in "${FLOW_GATE_NODE:-}" "${root}/eds-quarkus/.quinoa/node/node" "$(command -v node || true)"; do
        [[ -n "${candidate}" && -x "${candidate}" ]] || continue
        version=$("${candidate}" --version 2> /dev/null || true)
        major="${version#v}"
        major="${major%%.*}"
        if [[ "${major}" =~ ^[0-9]+$ ]] && [[ "${major}" -ge 24 ]]; then
            node="${candidate}"
            return 0
        fi
    done
    return 1
}

# Absolute, as the stone and node run in the work folder
given="${jar}"
jar="$(readlink -f "${jar}" 2> /dev/null || true)"
[[ -f "${jar}" ]] || notRun "the stone's JAR ${given} is missing: run ./eds.sh build rune"
given="${tolk}"
[[ -z "${tolk}" ]] || tolk="$(readlink -f "${tolk}" 2> /dev/null || true)"
[[ -n "${tolk}" && -f "${tolk}" && -x "${tolk}" ]] || notRun "the Tolk binary of this computer is missing (${given:-none given}): run ./eds.sh build tolk"
command -v java > /dev/null || notRun "java is not on the PATH"
command -v curl > /dev/null || notRun "curl is not on the PATH"
pickNode || notRun "Node 24 or later is missing: build Rune once (./eds.sh build rune), Quinoa installs one in eds-quarkus/.quinoa/node"
[[ -f "${webui}/node_modules/vite/bin/vite.js" ]] || notRun "${webui}/node_modules is missing: run ./eds.sh build rune"
[[ -d "${webui}/src/api" ]] || notRun "the generated client ${webui}/src/api is missing: run ./eds.sh build rune"
[[ -f "${root}/eds-quarkus/src/test/resources/test-masterkey.txt" ]] || notRun "the test MasterKey of the repository is missing"

work="$(mktemp -d -t eds-flow-XXXXXX)"
# A copy of the test MasterKey with the mode the stone wants (git keeps it group-readable), at a path which needs no escaping.
install -m 600 "${root}/eds-quarkus/src/test/resources/test-masterkey.txt" "${work}/masterkey"

# The variables of the caller which must not reach the stone, as arguments of env. The array is never empty
# (bash before 4.4 takes an empty one for unset under set -u); NODE_USE_ENV_PROXY would make node use a proxy.
scrub=(-u NODE_USE_ENV_PROXY)
for name in $(compgen -e); do
    case "${name}" in
        EDS_* | QUARKUS_*) scrub+=(-u "${name}") ;;
    esac
done

# ------------------------------------------------------------------------------
# A stone
# ------------------------------------------------------------------------------
function freePorts() {
    "${node}" -e 'const net = require("net"); const a = net.createServer(); const b = net.createServer();
        a.listen(0, "127.0.0.1", () => b.listen(0, "127.0.0.1", () => { console.log(a.address().port + " " + b.address().port); a.close(); b.close(); }));'
}

# Ready: the health check of the management port says 200. Without a proxy, as every curl of the project.
function awaitReady() {
    local deadline=$((SECONDS + READY_LIMIT)) code
    while [[ ${SECONDS} -lt ${deadline} ]]; do
        isRunning "${stonePid}" || return 1
        code=$(curl -q --noproxy '*' -s -o /dev/null -w '%{http_code}' --max-time 2 "http://127.0.0.1:${mport}/q/health/ready" || true)
        # Our own stone, still: a stone which died on a bind clash of the management port is not the one which answered
        [[ "${code}" == 200 ]] && isRunning "${stonePid}" && return 0
        sleep 0.5
    done
    return 1
}

# Starts a test stone and waits until it is ready; takes the ports again, up to three times, if
# another process took one between the choice and the bind.
function startStone() {
    local name="${1}" log="${work}/${1}.log" attempt
    for attempt in 1 2 3; do
        if [[ ${attempt} -eq 1 && -n "${FLOW_GATE_PORTS:-}" ]]; then
            read -r port mport <<< "${FLOW_GATE_PORTS}"
        else
            read -r port mport <<< "$(freePorts)"
        fi
        echo "flow-gate: ${name}: start of a stone, attempt ${attempt}, ports ${port} and ${mport}"
        (
            cd "${work}" && exec env "${scrub[@]}" EDS_TEST_STONE=true EDS_MASTERKEY_URL="file://${work}/masterkey" \
                java -Dquarkus.http.host=127.0.0.1 -Dquarkus.http.port="${port}" -Dquarkus.management.port="${mport}" -jar "${jar}"
        ) > "${log}" 2>&1 &
        stonePid=$!
        echo "${stonePid}" > "${work}/${name}.pid"
        watch "${stonePid}" "${FLOW_GATE_STONE_LIMIT:-1200}"
        stoneWatch="${watchPid}"
        if awaitReady; then
            return 0
        fi
        stopStone
        grep -q -e 'Address already in use' -e 'seems to be in use' "${log}" || break
    done
    failed "the stone for ${name} did not become ready" "${log}"
}

# ------------------------------------------------------------------------------
# A script of Rune against a stone of its own; sets count to its checks
# ------------------------------------------------------------------------------
count=0
function runScript() {
    local name="${1}" out="${work}/${1}.out" code=0
    shift
    startStone "${name}"
    (
        cd "${work}" && exec env "${scrub[@]}" TMPDIR="${work}" "${node}" "${webui}/scripts/flow/${name}.ts" "http://127.0.0.1:${port}" "$@"
    ) > "${out}" 2>&1 &
    nodePid=$!
    echo "${nodePid}" > "${work}/${name}-node.pid"
    watch "${nodePid}" "${NODE_LIMIT}"
    nodeWatch="${watchPid}"
    wait "${nodePid}" || code=$?
    stopNode
    local errors
    errors=$(grep -c ' ERROR ' "${work}/${name}.log" || true)
    stopStone
    echo "flow-gate: ${name}: exit code ${code}, ${errors} ERROR lines in the log of the stone (not a failure)"
    [[ ${code} -eq 0 ]] || failed "${name} ended with the exit code ${code}" "${out}"
    count=$(sed -n "s/^${name}: \([0-9][0-9]*\) checks passed\.\$/\1/p" "${out}" | tail -n 1)
    [[ -n "${count}" && "${count}" -gt 0 ]] || failed "${name} did not end with a line '${name}: N checks passed.' (N more than 0)" "${out}"
}

echo "flow-gate: stone ${jar}, Tolk ${tolk}, node ${node}, work folder ${work}"
start=${SECONDS}
( cd "${webui}" && exec "${node}" node_modules/vite/bin/vite.js build --config vite.flow.config.ts ) > "${work}/vite.log" 2>&1 &
nodePid=$!
watch "${nodePid}" "${VITE_LIMIT}"
nodeWatch="${watchPid}"
viteCode=0
wait "${nodePid}" || viteCode=$?
stopNode
[[ ${viteCode} -eq 0 ]] || failed "the build of the flow test (vite) failed (exit code ${viteCode})" "${work}/vite.log"
echo "flow-gate: the flow test is built ($((SECONDS - start)) s)"

runScript flow
flowChecks="${count}"
runScript together "${tolk}"
togetherChecks="${count}"

# 'tolk monitor' is the stones view for a terminal (T7). Here its input and output are files: it must say so, name
# 'tolk status' and end with exit code 2, before it opens a container or asks a stone. (Not counted in the checks above.)
monitorCode=0
"${tolk}" monitor < /dev/null > "${work}/monitor.out" 2>&1 || monitorCode=$?
if [[ ${monitorCode} -ne 2 ]] || ! grep -q 'tolk status' "${work}/monitor.out"; then
    failed "tolk monitor without a terminal must exit with code 2 and name 'tolk status' (exit code ${monitorCode})" "${work}/monitor.out"
fi
echo "flow-gate: tolk monitor without a terminal: exit code 2, names 'tolk status'"

keep=false
echo "flow ${flowChecks} checks, together ${togetherChecks} checks"
