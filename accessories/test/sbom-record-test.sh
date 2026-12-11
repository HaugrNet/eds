#!/bin/bash
# ==============================================================================
# sbom-record-test.sh - tests of the Tolk part of the SBOM gate of eds.sh
# ------------------------------------------------------------------------------
# The Tolk scan is recorded and does not fail the build on findings in the Go
# standard library (purl pkg:golang/stdlib@) while the Go of the binaries is older than
# tolkGoFixed (inc27), and only when Grype lists a fix at or before tolkGoFixed.
# This script sources accessories/sbom-record.sh, takes the real functions sbomScan,
# sbomCheckGo, sbomCount, ok and fail out of eds.sh (eds.sh runs its command when it
# is loaded, so it cannot be sourced), and runs them against fixtures and fake
# git, syft, grype and go programs. It reads the call site in eds.sh with grep,
# which is a weak test: the real DoD build is the other check.
#
#   bash accessories/test/sbom-record-test.sh
#
# SBOM_TEST_EDS and SBOM_TEST_LIB name other copies of eds.sh and sbom-record.sh
# (used to run the mutations). Exit 0 when every case passes, 1 otherwise.
# It needs bash, jq, sort, sed, column, mktemp and the tools of a normal shell.
# ==============================================================================

root="$(cd "$(dirname "$(readlink -f "$0")")/../.." && pwd)"
eds="${SBOM_TEST_EDS:-${root}/eds.sh}"
lib="${SBOM_TEST_LIB:-${root}/accessories/sbom-record.sh}"
tmp="$(mktemp -d)"
trap 'rm -rf "${tmp}"' EXIT

passed=0
failed=0

# check NAME EXPECTED ACTUAL
function check() {
    if [[ "${2}" == "${3}" ]]; then
        passed=$((passed + 1))
        echo "  pass  ${1}"
    else
        failed=$((failed + 1))
        echo "  FAIL  ${1}: expected '${2}', got '${3}'"
    fi
}

# contains NAME TEXT FILE: the file has the text
function contains() {
    if grep -qF -- "${2}" "${3}" 2> /dev/null; then
        passed=$((passed + 1))
        echo "  pass  ${1}"
    else
        failed=$((failed + 1))
        echo "  FAIL  ${1}: '${2}' not in ${3##*/}"
    fi
}

# lacks NAME TEXT FILE: the file does not have the text
function lacks() {
    if grep -qF -- "${2}" "${3}" 2> /dev/null; then
        failed=$((failed + 1))
        echo "  FAIL  ${1}: '${2}' is in ${3##*/}"
    else
        passed=$((passed + 1))
        echo "  pass  ${1}"
    fi
}

# ------------------------------------------------------------------------------
# What the tests load
# ------------------------------------------------------------------------------
if [[ -f "${lib}" ]]; then
    # shellcheck source=/dev/null
    source "${lib}"
else
    failed=$((failed + 1))
    echo "  FAIL  ${lib} does not exist"
fi
for name in ok fail sbomCount sbomScan sbomCheckGo; do
    sed -n "/^function ${name}() {/,/^}/p" "${eds}" > "${tmp}/fn-${name}.sh"
    if [[ ! -s "${tmp}/fn-${name}.sh" ]]; then
        failed=$((failed + 1))
        echo "  FAIL  function ${name} is not in ${eds} (or does not end with } in column 0)"
    fi
    # shellcheck source=/dev/null
    source "${tmp}/fn-${name}.sh"
done

# Fake programs first on the PATH: each prints a fixed line, the report of grype is a fixture
mkdir -p "${tmp}/bin" "${tmp}/bare" "${tmp}/dist" "${tmp}/target" "${tmp}/logs"
cat > "${tmp}/bin/git" <<'FAKE'
#!/bin/bash
[[ "${FAKE_GIT_FAIL}" == 1 ]] && exit 1
case "$*" in
    *rev-parse*) echo "0123abcd" ;;
    *status*) [[ "${FAKE_GIT_DIRTY}" == 1 ]] && echo " M eds.sh" ;;
esac
FAKE
cat > "${tmp}/bin/syft" <<'FAKE'
#!/bin/bash
echo "syft 1.0.0"
FAKE
cat > "${tmp}/bin/go" <<'FAKE'
#!/bin/bash
echo "go version ${FAKE_GO:-go1.26.8} linux/amd64"
FAKE
cat > "${tmp}/bin/grype" <<'FAKE'
#!/bin/bash
if [[ "${1}" == --version ]]; then echo "grype 2.0.0"; exit 0; fi
if [[ "${1} ${2}" == "db status" ]]; then
    [[ "${FAKE_DB_FAIL}" == 1 ]] && exit 1
    printf 'Status: valid\nBuilt: 2026-12-05\n'
    exit 0
fi
[[ "${FAKE_GRYPE_FAIL}" == 1 ]] && exit 1
for arg in "$@"; do
    [[ "${arg}" == json=* ]] && cp "${FAKE_REPORT}" "${arg#json=}"
done
FAKE
chmod +x "${tmp}/bin/"*
# A PATH with the tools of a normal shell, and no git, sha256sum or shasum
for tool in bash sh jq sort head tail sed grep cat date mv mkdir rm wc tr column uname basename dirname mktemp cut printf ls; do
    found="$(command -v "${tool}")"
    [[ -n "${found}" && "${found}" == /* ]] && ln -sf "${found}" "${tmp}/bare/${tool}"
done
export PATH="${tmp}/bin:${PATH}"
bareSystemPath="${tmp}/bare"

# mksbom FILE MODULE VERSION...: a CycloneDX file with one Go standard library component per
# VERSION (NONE: no version key, EMPTY: an empty version) and, when MODULE is yes, one module
function mksbom() {
    local file="${1}" module="${2}"
    shift 2
    jq -n --arg module "${module}" --args '
        ($ARGS.positional | map(
            if . == "NONE" then {name: "stdlib", purl: "pkg:golang/stdlib@x"}
            elif . == "EMPTY" then {name: "stdlib", purl: "pkg:golang/stdlib@", version: ""}
            else {name: "stdlib", purl: ("pkg:golang/stdlib@" + .), version: .} end)) as $std
        | {bomFormat: "CycloneDX", specVersion: "1.6",
           components: ($std + (if $module == "yes" then [{name: "bubbletea", purl: "pkg:golang/github.com/charmbracelet/bubbletea@v1.0.0", version: "v1.0.0"}] else [] end))}' "${@}" > "${file}"
}

# mkreport FILE SPEC...: a report of Grype with one match for each. A SPEC is SEVERITY:NAME, or
# SEVERITY:NAME:FIX:PURL (FIX "1.26.9/not-fixed": a fix state, after a slash): FIX is the fix versions, separated by commas (default 1.26.9; NONE = no fix, as
# Grype writes it: an empty list and the state not-fixed), PURL is the package URL (default
# pkg:golang/stdlib@1.26.8 for the name stdlib, pkg:golang/NAME@1.0 for any other name)
function mkreport() {
    local file="${1}"
    shift
    jq -n --args '{matches: ($ARGS.positional | to_entries | map(
        (.value | split(":")) as $p
        | (($p[2] // "1.26.9") | split("/")) as $f
        | $f[0] as $fix
        | {vulnerability: {id: ("CVE-" + (.key | tostring)), severity: $p[0],
                           fix: (if $fix == "NONE" then {versions: [], state: "not-fixed"}
                                 else {versions: ($fix | split(",")), state: ($f[1] // "fixed")} end)},
           artifact: {name: $p[1], version: "1.26.8",
                      purl: (($p[3:] | join(":") | select(. != "")) // (if $p[1] == "stdlib" then "pkg:golang/stdlib@1.26.8" else "pkg:golang/" + $p[1] + "@1.0" end))}}))}' "${@}" > "${file}"
}

# ------------------------------------------------------------------------------
echo "versionAtLeast"
function va() { if versionAtLeast "${1}" "${2}"; then echo true; else echo false; fi; }
check "1.26.8 < 1.26.9" false "$(va 1.26.8 1.26.9)"
check "1.26.9 = 1.26.9" true "$(va 1.26.9 1.26.9)"
check "1.26.10 > 1.26.9 (a string compare gets it wrong)" true "$(va 1.26.10 1.26.9)"
check "1.27 > 1.26.9" true "$(va 1.27 1.26.9)"
check "1.26 < 1.26.9" false "$(va 1.26 1.26.9)"
check "empty" false "$(va "" 1.26.9)"
check "v1.26.9 is not a version here" false "$(va v1.26.9 1.26.9)"
check "go1.26.9 is not a version here" false "$(va go1.26.9 1.26.9)"
check "1.26.9-X:y is not a version" false "$(va 1.26.9-X:y 1.26.9)"
check "devel +abc is not a version" false "$(va "devel +abc" 1.26.9)"

# ------------------------------------------------------------------------------
echo "sbomStdlib and sbomStdlibBad"
function std() { local f="${tmp}/std.json"; mksbom "${f}" yes "${@}"; sbomStdlib "${f}"; }
function bad() { local f="${tmp}/std.json"; mksbom "${f}" yes "${@}"; sbomStdlibBad "${f}"; }
check "1.26.8" 1.26.8 "$(std 1.26.8)"
check "go1.26.8" 1.26.8 "$(std go1.26.8)"
check "v1.26.8" 1.26.8 "$(std v1.26.8)"
check "the oldest of 1.26.9 and 1.26.8" 1.26.8 "$(std 1.26.9 1.26.8)"
check "the oldest of 1.26.10 and 1.26.9" 1.26.9 "$(std 1.26.10 1.26.9)"
check "none gives empty" "" "$(std)"
check "1.26.9-X:y gives no version" "" "$(std 1.26.9-X:y)"
check "devel +abc gives no version" "" "$(std "devel +abc")"
check "an empty version gives no version" "" "$(std EMPTY)"
check "a component with no version key gives no version" "" "$(std NONE)"
check "an unparsable one beside a good one: the good one" 1.26.9 "$(std "devel +abc" 1.26.9)"
check "1.26.9-X:y is unparsable" "1.26.9-X:y" "$(bad 1.26.9-X:y)"
check "devel +abc is unparsable" "devel +abc" "$(bad "devel +abc")"
check "an empty version is unparsable" "(no version)" "$(bad EMPTY)"
check "a component with no version key is unparsable" "(no version)" "$(bad NONE)"
check "go1.26.8 is parsable" "" "$(bad go1.26.8)"

# ------------------------------------------------------------------------------
echo "tolkNote"
tolkGoFixed="1.26.9"
NOTE_HEAD="findings are recorded, not failing: the Go of the binaries is"
NOTE_RULE="; a finding is recorded only when Grype lists a fix on the same Go line, at or before 1.26.9; any other still fails"
function note() { local f="${tmp}/note.json"; mksbom "${f}" yes "${@}"; tolkNote "${f}"; }
check "1.26.8 is recorded, not failing" "${NOTE_HEAD} 1.26.8${NOTE_RULE}" "$(note 1.26.8)"
check "1.26.9 blocks (no note)" "" "$(note 1.26.9)"
check "1.26.10 blocks (no note)" "" "$(note 1.26.10)"
check "go1.27.0 blocks (no note)" "" "$(note go1.27.0)"
check "no stdlib: unknown" "${NOTE_HEAD} unknown${NOTE_RULE}" "$(note)"

# ------------------------------------------------------------------------------
echo "no sort -V (a sort which does not know it, or no sort at all)"
mkdir -p "${tmp}/nosort"
printf '#!/bin/bash\necho "sort: invalid option -- V" >&2\nexit 2\n' > "${tmp}/nosort/sort"
chmod +x "${tmp}/nosort/sort"
for version in 1.26.9 1.27.0 go1.26.9 v1.26.9 1.26.10; do
    check "${version} still blocks without sort -V" "" "$(PATH="${tmp}/nosort:${PATH}" note "${version}")"
    check "${version} is read without sort -V" "$(echo "${version}" | sed 's/^go//; s/^v//')" "$(PATH="${tmp}/nosort:${PATH}" std "${version}")"
done
check "1.26.8 is still recorded without sort -V" true "$([[ -n "$(PATH="${tmp}/nosort:${PATH}" note 1.26.8)" ]] && echo true || echo false)"
check "the oldest of 1.26.9 and 1.26.8 without sort -V" 1.26.8 "$(PATH="${tmp}/nosort:${PATH}" std 1.26.9 1.26.8)"
check "the oldest of 1.26.10 and 1.26.9 without sort -V" 1.26.9 "$(PATH="${tmp}/nosort:${PATH}" std 1.26.10 1.26.9)"
check "the oldest of 1.27 and 1.26.9 without sort -V" 1.26.9 "$(PATH="${tmp}/nosort:${PATH}" std 1.27 1.26.9)"
failures=()
tolkDist="${tmp}/dist"
touch "${tmp}/dist/tolk-1-linux-amd64" "${tmp}/dist/tolk-1-darwin-arm64"
mksbom "${tmp}/go.json" yes 1.26.9 1.26.9
PATH="${tmp}/nosort:${PATH}" sbomCheckGo "Tolk (Go)" "${tmp}/go.json" > "${tmp}/out" 2>&1
contains "sbomCheckGo reads the Go without sort -V" "Go 1.26.9" "${tmp}/out"

# ------------------------------------------------------------------------------
echo "sbomCounts"
mkreport "${tmp}/report.json" Critical:a Critical:a High:a High:a High:a Medium:a
check "2 Critical, 3 High, 1 Medium" "2 Critical, 3 High, 1 Medium" "$(sbomCounts "${tmp}/report.json")"
mkreport "${tmp}/report.json"
check "no findings" "no findings" "$(sbomCounts "${tmp}/report.json")"

# ------------------------------------------------------------------------------
echo "sbomScan (the function of eds.sh)"
scriptDir="${tmp}"
targetDir="${tmp}/target"
logDir="${tmp}/logs"
failures=()
sbomLog=()
sbomNoted=()
echo '{"bomFormat": "CycloneDX"}' > "${tmp}/in.json"
NOTE="${NOTE_HEAD} 1.26.8${NOTE_RULE}"
export FAKE_REPORT="${tmp}/fake-report.json"

# scan LABEL NOTE: runs sbomScan on the fixture; output in ${tmp}/out, failures and the arrays are kept
function scan() {
    failures=()
    sbomLog=()
    sbomNoted=()
    sbomScan "${1}" "${tmp}/in.json" "r.json" "${2}" > "${tmp}/out" 2>&1
}

mkreport "${FAKE_REPORT}" High:stdlib High:stdlib High:stdlib Medium:stdlib
scan "Tolk (Go)" "${NOTE}"
contains "note, stdlib only: a [..] line" "  [..]   Tolk (Go): 3 High, 1 Medium (${NOTE}; 3 High or Critical matches in the Go standard library not counted, 3 distinct)" "${tmp}/out"
lacks "note, stdlib only: no [FAIL]" "[FAIL]" "${tmp}/out"
check "note, stdlib only: no failure" 0 "${#failures[@]}"
check "note, stdlib only: one log line" 1 "${#sbomLog[@]}"
check "note, stdlib only: the findings are noted for the record" true "$([[ ${#sbomNoted[@]} -ge 1 ]] && echo true || echo false)"

scan "Tolk (Go)" ""
contains "empty note, same report: [FAIL]" "  [FAIL] Tolk (Go): 3 High, 1 Medium" "${tmp}/out"
lacks "empty note, same report: no [..]" "[..]" "${tmp}/out"
check "empty note, same report: one failure" 1 "${#failures[@]}"

mkreport "${FAKE_REPORT}" High:stdlib High:stdlib High:bubbletea
scan "Tolk (Go)" "${NOTE}"
contains "note and one module finding: [FAIL]" "  [FAIL] Tolk (Go): 3 High" "${tmp}/out"
contains "note and one module finding: the module is listed" "bubbletea" "${tmp}/out"
check "note and one module finding: one failure" 1 "${#failures[@]}"

export FAKE_GRYPE_FAIL=1
scan "Tolk (Go)" "${NOTE}"
contains "grype fails, with a note: scan failed" "  [FAIL] Tolk (Go): scan failed" "${tmp}/out"
check "grype fails, with a note: one failure" 1 "${#failures[@]}"
scan "Tolk (Go)" ""
contains "grype fails, no note: scan failed" "  [FAIL] Tolk (Go): scan failed" "${tmp}/out"
unset FAKE_GRYPE_FAIL

mkreport "${FAKE_REPORT}" Medium:stdlib
scan "Tolk (Go)" "${NOTE}"
contains "no severe findings, with a note: [OK]" "  [OK]   Tolk (Go): 1 Medium" "${tmp}/out"
scan "Tolk (Go)" ""
contains "no severe findings, no note: [OK]" "  [OK]   Tolk (Go): 1 Medium" "${tmp}/out"
check "no severe findings: no failure" 0 "${#failures[@]}"

failures=()
sbomScan "Tolk (Go)" "${tmp}/missing.json" "r.json" "${NOTE}" > "${tmp}/out" 2>&1
contains "no SBOM: [FAIL]" "  [FAIL] Tolk (Go): no SBOM to scan" "${tmp}/out"

# What the record covers: a stdlib finding is recorded only when the Go standard library of Grype's
# report (the purl pkg:golang/stdlib@) lists a fix at or before tolkGoFixed. Anything else keeps failing.
echo "sbomScan: what the record covers"
mkreport "${FAKE_REPORT}" High:stdlib:1.26.9
scan "Tolk (Go)" "${NOTE}"
check "stdlib fixed in 1.26.9: recorded, no failure" 0 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:go1.26.9
scan "Tolk (Go)" "${NOTE}"
check "stdlib fixed in go1.26.9 (a go prefix): recorded" 0 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:1.26.9,1.27.2 Critical:stdlib:1.27.2,1.26.9
scan "Tolk (Go)" "${NOTE}"
check "stdlib fixed in 1.26.9 and in 1.27.2 listed together: recorded" 0 "${#failures[@]}"
contains "stdlib fixed in 1.26.9 and 1.27.2: the [..] line" "2 High or Critical matches in the Go standard library not counted" "${tmp}/out"
mkreport "${FAKE_REPORT}" High:stdlib:1.26.8
scan "Tolk (Go)" "${NOTE}"
check "stdlib fixed in 1.26.8 (before 1.26.9): recorded" 0 "${#failures[@]}"

mkreport "${FAKE_REPORT}" High:stdlib:v1.26.9
scan "Tolk (Go)" "${NOTE}"
check "stdlib fixed in v1.26.9 (a v prefix): recorded" 0 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:1.25.12,1.26.9
scan "Tolk (Go)" "${NOTE}"
check "stdlib of 1.26 fixed in 1.25.12 and 1.26.9 (the fix on its own line counts): recorded" 0 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:1.25.12,1.26.10
scan "Tolk (Go)" "${NOTE}"
check "stdlib of 1.26 fixed in 1.25.12 and 1.26.10 (the 1.26 fix is after 1.26.9): one failure" 1 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:1.24.13
scan "Tolk (Go)" "${NOTE}"
contains "stdlib of 1.26 fixed only in 1.24.13 (another line, which 1.26.9 does not have): [FAIL]" "  [FAIL] Tolk (Go): 1 High" "${tmp}/out"
check "stdlib of 1.26 fixed only in 1.24.13: one failure" 1 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:1.26.9:pkg:golang/stdlib@go1.26.8
scan "Tolk (Go)" "${NOTE}"
check "the purl version with a go prefix is read: recorded" 0 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:1.26.9:pkg:golang/stdlib@
scan "Tolk (Go)" "${NOTE}"
check "the purl without a version: no line, one failure" 1 "${#failures[@]}"

mkreport "${FAKE_REPORT}" High:stdlib:1.26.9:pkg:golang/stdlib@1
scan "Tolk (Go)" "${NOTE}"
check "the purl with a major version only (1): no Go line, one failure" 1 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:1.26.9/not-fixed
scan "Tolk (Go)" "${NOTE}"
check "a fix listed with the state not-fixed does not count: one failure" 1 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:1.26.9/wont-fix
scan "Tolk (Go)" "${NOTE}"
check "a fix listed with the state wont-fix does not count: one failure" 1 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:1.26.9/fixed
scan "Tolk (Go)" "${NOTE}"
check "a fix listed with the state fixed counts: recorded" 0 "${#failures[@]}"
echo '{"matches": [{"vulnerability": {"id": "CVE-1", "severity": "High", "fix": {"versions": ["1.26.9"]}}, "artifact": {"name": "stdlib", "purl": "pkg:golang/stdlib@1.26.8"}}]}' > "${FAKE_REPORT}"
scan "Tolk (Go)" "${NOTE}"
check "a fix without a state but with versions counts: recorded" 0 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:1.26.9:pkg:npm/stdlib@1.0
scan "Tolk (Go)" "${NOTE}"
contains "High in an npm package named stdlib: [FAIL]" "  [FAIL] Tolk (Go): 1 High" "${tmp}/out"
check "High in an npm package named stdlib: one failure" 1 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:1.26.9:pkg:golang/example.com/stdlib@1.0
scan "Tolk (Go)" "${NOTE}"
check "High in a Go module named stdlib (not the standard library): one failure" 1 "${#failures[@]}"
mkreport "${FAKE_REPORT}" Critical:stdlib:NONE
scan "Tolk (Go)" "${NOTE}"
contains "stdlib Critical with no fix: [FAIL]" "  [FAIL] Tolk (Go): 1 Critical" "${tmp}/out"
contains "stdlib Critical with no fix: listed as no fix" "no fix" "${tmp}/out"
check "stdlib Critical with no fix: one failure" 1 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:1.27.0
scan "Tolk (Go)" "${NOTE}"
contains "stdlib High fixed only in 1.27.0: [FAIL]" "  [FAIL] Tolk (Go): 1 High" "${tmp}/out"
check "stdlib High fixed only in 1.27.0: one failure" 1 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:1.26.10
scan "Tolk (Go)" "${NOTE}"
check "stdlib High fixed only in 1.26.10 (after 1.26.9): one failure" 1 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:devel
scan "Tolk (Go)" "${NOTE}"
check "stdlib High with a fix which is no release number: one failure" 1 "${#failures[@]}"
mkreport "${FAKE_REPORT}" High:stdlib:1.26.9 High:stdlib:1.27.0 High:stdlib:NONE
scan "Tolk (Go)" "${NOTE}"
contains "one recordable, two not: the count of the failure is 2" "  [FAIL] Tolk (Go): 3 High" "${tmp}/out"
check "one recordable, two not: one failure line" 1 "${#failures[@]}"
check "one recordable, two not: two findings listed" 2 "$(grep -c 'stdlib 1.26.8' "${tmp}/out")"
mkreport "${FAKE_REPORT}" High:stdlib:1.27.0
scan "Tolk (Go)" ""
check "no note: a stdlib finding fails whatever its fix" 1 "${#failures[@]}"

# A report which is not a Grype report is a failure, never an [OK] (all scans, with and without a note)
echo "sbomScan: a bad report"
: > "${FAKE_REPORT}"
scan "Maven" ""
contains "an empty report: [FAIL] with the file" "  [FAIL] Maven: scan report is not a Grype report: ${tmp}/target/r.json" "${tmp}/out"
lacks "an empty report: no [OK]" "[OK]" "${tmp}/out"
check "an empty report: one failure" 1 "${#failures[@]}"
echo "this is not json" > "${FAKE_REPORT}"
scan "Rune (npm)" ""
contains "a report which is not JSON: [FAIL]" "  [FAIL] Rune (npm): scan report is not a Grype report: " "${tmp}/out"
check "a report which is not JSON: one failure" 1 "${#failures[@]}"
echo '{"descriptor": {}}' > "${FAKE_REPORT}"
scan "Tolk (Go)" "${NOTE}"
contains "JSON without matches, with a note: [FAIL]" "  [FAIL] Tolk (Go): scan report is not a Grype report: " "${tmp}/out"
check "JSON without matches, with a note: one failure" 1 "${#failures[@]}"
echo '{"matches": null}' > "${FAKE_REPORT}"
scan "Maven" ""
check "matches which is null: one failure" 1 "${#failures[@]}"
echo '[]' > "${FAKE_REPORT}"
scan "Maven" ""
check "a JSON array, not an object: one failure" 1 "${#failures[@]}"
echo '{"matches": [1]}' > "${FAKE_REPORT}"
scan "Maven" ""
contains "a match which is a number: [FAIL]" "  [FAIL] Maven: scan report is not a Grype report: " "${tmp}/out"
check "a match which is a number: one failure" 1 "${#failures[@]}"
echo '{"matches": [{"vulnerability": {"id": "CVE-1", "severity": "High", "fix": {"versions": "1.26.9"}}, "artifact": {"name": "stdlib", "purl": "pkg:golang/stdlib@1.26.8"}}]}' > "${FAKE_REPORT}"
scan "Tolk (Go)" "${NOTE}"
contains "fix versions which are a string: [FAIL]" "  [FAIL] Tolk (Go): scan report is not a Grype report: " "${tmp}/out"
lacks "fix versions which are a string: no [OK]" "[OK]" "${tmp}/out"
check "fix versions which are a string: one failure" 1 "${#failures[@]}"
echo '{"matches": [{"vulnerability": {"id": "CVE-1", "severity": "High", "fix": {"versions": ["1.26.9"]}}, "artifact": {"name": "stdlib", "purl": 5}}]}' > "${FAKE_REPORT}"
scan "Tolk (Go)" "${NOTE}"
check "a purl which is a number: one failure" 1 "${#failures[@]}"
lacks "a purl which is a number: no [OK]" "[OK]" "${tmp}/out"
echo '{"matches": [{"vulnerability": {"id": "CVE-1", "severity": "High", "fix": {"versions": {"a": "1.26.9"}}},
    "artifact": {"name": "stdlib", "purl": "pkg:golang/stdlib@1.26.8"}}]}' > "${FAKE_REPORT}"
scan "Tolk (Go)" "${NOTE}"
contains "fix versions which are an object: [FAIL]" "  [FAIL] Tolk (Go): scan report is not a Grype report: " "${tmp}/out"
check "fix versions which are an object: one failure" 1 "${#failures[@]}"
echo '{"matches": [{"vulnerability": {"id": "CVE-1", "severity": "High", "fix": {"versions": [1.26]}}, "artifact": {"name": "stdlib", "purl": "pkg:golang/stdlib@1.26.8"}}]}' > "${FAKE_REPORT}"
scan "Tolk (Go)" "${NOTE}"
contains "fix versions which are numbers: [FAIL]" "  [FAIL] Tolk (Go): scan report is not a Grype report: " "${tmp}/out"
echo '{"matches": [{"vulnerability": {"id": "CVE-1"}, "artifact": {"name": "x"}}]}' > "${FAKE_REPORT}"
scan "Maven" ""
check "a match without a severity: one failure" 1 "${#failures[@]}"
mkreport "${FAKE_REPORT}"
scan "Maven" ""
contains "a valid report with zero matches: [OK]" "  [OK]   Maven: no findings" "${tmp}/out"
check "a valid report with zero matches: no failure" 0 "${#failures[@]}"
scan "Tolk (Go)" "${NOTE}"
contains "a valid report with zero matches, with a note: [OK]" "  [OK]   Tolk (Go): no findings" "${tmp}/out"
check "a valid report with zero matches, with a note: no failure" 0 "${#failures[@]}"

# ------------------------------------------------------------------------------
echo "sbomCheckGo (the function of eds.sh)"
tolkDist="${tmp}/dist"
touch "${tmp}/dist/tolk-1-linux-amd64" "${tmp}/dist/tolk-1-darwin-arm64" "${tmp}/dist/tolk.1"
function gocheck() { failures=(); mksbom "${tmp}/go.json" "${@}"; sbomCheckGo "Tolk (Go)" "${tmp}/go.json" > "${tmp}/out" 2>&1; }
gocheck yes 1.26.8 1.26.8
contains "good SBOM: [OK] with the Go and the counts" "  [OK]   Tolk (Go): Go 1.26.8, 2 standard library components, 2 binaries" "${tmp}/out"
check "good SBOM: no failure" 0 "${#failures[@]}"
gocheck yes 1.26.8 "devel +abc"
contains "an unreadable Go version: [FAIL] with the string" "  [FAIL] Tolk (Go): the Go version of the binaries could not be read: devel +abc" "${tmp}/out"
gocheck yes 1.26.8 NONE
contains "a component without a version: [FAIL]" "could not be read: (no version)" "${tmp}/out"
gocheck yes 1.26.8
contains "one standard library component for two binaries: [FAIL]" "  [FAIL] Tolk (Go): 1 Go standard library components in the SBOM for 2 Tolk binaries" "${tmp}/out"
gocheck yes 1.26.8 1.26.8 1.26.8
contains "three standard library components for two binaries: [FAIL]" "3 Go standard library components in the SBOM for 2 Tolk binaries" "${tmp}/out"
gocheck yes
contains "no standard library: [FAIL]" "  [FAIL] Tolk (Go): no Go standard library in the SBOM" "${tmp}/out"
gocheck no 1.26.8 1.26.8
contains "no module: [FAIL]" "  [FAIL] Tolk (Go): no Go module in the SBOM" "${tmp}/out"
# A version which cannot be determined although there are standard library components fails
function sbomStdlib() { :; }
gocheck yes 1.26.8 1.26.8
contains "an empty oldest Go: [FAIL]" "  [FAIL] Tolk (Go): the Go version of the binaries could not be determined" "${tmp}/out"
# shellcheck source=/dev/null
source "${lib}"
gocheck yes 1.26.8 1.26.8
contains "the real sbomStdlib is back: [OK]" "  [OK]   Tolk (Go): Go 1.26.8, 2 standard library components, 2 binaries" "${tmp}/out"

# ------------------------------------------------------------------------------
echo "sbomRecord"
sbomRecordFile="${tmp}/target/sbom-gate.txt"
tolkSbom="${tmp}/tolk.json"
mkdir -p "${tmp}/scripts"
echo "ignore: []" > "${tmp}/.grype.yaml"
echo "abc  tolk-1-linux-amd64" > "${tmp}/dist/SHA256SUMS"
mksbom "${tolkSbom}" yes 1.26.8 1.26.8
failures=("Maven: contains no components")
sbomLog=("Maven: no findings" "Tolk (Go): 3 High (${NOTE})")
sbomNoted=("High  CVE-1  stdlib 1.26.8  fixed in 1.26.9")
rec="${sbomRecordFile}"
rm -f "${rec}"
sbomRecord true > "${tmp}/out" 2>&1
status=$?
check "the record is written, status 0" 0 "${status}"
contains "record: date" "date: 20" "${rec}"
contains "record: commit" "commit: 0123abcd" "${rec}"
lacks "record: clean tree" "(dirty)" "${rec}"
contains "record: failed step" "failed steps: 1" "${rec}"
contains "record: failed step name" "Maven: contains no components" "${rec}"
contains "record: syft" "syft: syft 1.0.0" "${rec}"
contains "record: grype" "grype: grype 2.0.0" "${rec}"
contains "record: host go" "go (host): go version go1.26.8 linux/amd64" "${rec}"
contains "record: grype db" "Built: 2026-12-05" "${rec}"
contains "record: .grype.yaml hash" ".grype.yaml sha256: " "${rec}"
contains "record: scan line, Maven" "Maven: no findings" "${rec}"
contains "record: scan line, Tolk with the note" "Tolk (Go): 3 High (${NOTE})" "${rec}"
contains "record: Go of the binaries" "go (binaries): 1.26.8" "${rec}"
lacks "record: host and binaries agree, no NOTE" "NOTE:" "${rec}"
contains "record: the SHA256SUMS of the binaries" "abc  tolk-1-linux-amd64" "${rec}"
contains "record: the findings which are not counted" "fixed in 1.26.9" "${rec}"
contains "record: licences" "Licences: not checked" "${rec}"
check "record: no temp file left" false "$([[ -e "${rec}.tmp" ]] && echo true || echo false)"

FAKE_GO=go1.26.9 sbomRecord true > "${tmp}/out" 2>&1
contains "record: host and binaries differ" "NOTE: the host Go and the Go of the binaries differ; the gate uses the binaries" "${rec}"

sbomRecord false > "${tmp}/out" 2>&1
contains "record without Tolk: not scanned" "Tolk (Go): not scanned, Tolk was not built in this run" "${rec}"
lacks "record without Tolk: no Go of the binaries" "go (binaries)" "${rec}"

FAKE_GIT_DIRTY=1 sbomRecord true > "${tmp}/out" 2>&1
contains "record: dirty tree" "commit: 0123abcd (dirty)" "${rec}"

FAKE_DB_FAIL=1 FAKE_GIT_FAIL=1 sbomRecord true > "${tmp}/out" 2>&1
status=$?
check "grype db status and git fail: status 0" 0 "${status}"
contains "grype db status fails: not available" "grype db: not available" "${rec}"
contains "git fails: unknown" "commit: unknown (not a git checkout)" "${rec}"

PATH="${bareSystemPath}" sbomRecord true > "${tmp}/out" 2>&1
status=$?
check "no git, syft, grype, go, sha256sum: status 0" 0 "${status}"
contains "no git: unknown" "commit: unknown (not a git checkout)" "${rec}"
contains "no syft: not available" "syft: not available" "${rec}"
contains "no grype: not available" "grype: not available" "${rec}"
contains "no go: not available" "go (host): not available" "${rec}"
contains "no sha256sum or shasum: not available" ".grype.yaml sha256: not available" "${rec}"

touch "${tmp}/afile"
sbomRecordFile="${tmp}/afile/x/sbom-gate.txt"
sbomRecord true > "${tmp}/out" 2>&1
status=$?
check "the record cannot be written: status 0" 0 "${status}"
contains "the record cannot be written: a [..] line" "[..]   the record" "${tmp}/out"
sbomRecordFile="${tmp}/target/sbom-gate.txt"

# ------------------------------------------------------------------------------
echo "the call sites in eds.sh (a source grep)"
contains "eds.sh sources sbom-record.sh" 'source "${scriptDir}/accessories/sbom-record.sh"' "${eds}"
contains "tolkGoFixed is a constant" 'readonly tolkGoFixed="' "${eds}"
contains "doBuild passes buildTolk" 'sbomChecks "${buildTolk}" "${images[@]}"' "${eds}"
contains "the Tolk scan gets the note of tolkNote, not a constant" \
    'sbomScan "Tolk (Go)" "${tolkSbom}" "grype-report-tolk-go.json" "$(tolkNote "${tolkSbom}")"' "${eds}"
contains "a run without Tolk says so" '[..]   Tolk (Go): not scanned (not built in this run)' "${eds}"
recordLine="$(grep -n 'sbomRecord "${withTolk}"' "${eds}" | tail -n 1 | cut -d: -f1)"
lastScanLine="$(grep -n '^[[:space:]]*sbomScan "' "${eds}" | tail -n 1 | cut -d: -f1)"
check "sbomRecord is called after the last scan" true "$([[ -n "${recordLine}" && -n "${lastScanLine}" && "${recordLine}" -gt "${lastScanLine}" ]] && echo true || echo false)"
contains "the record never fails the build" 'sbomRecord "${withTolk}" || true' "${eds}"

echo
echo "${passed} passed, ${failed} failed"
[[ "${failed}" -eq 0 ]]
