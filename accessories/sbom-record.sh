# ==============================================================================
# The Tolk part of the SBOM gate of eds.sh (sourced by it, never run alone): the
# Go version of the binaries, which decides whether the findings in the Go standard
# library fail the build, and the record of a gate run, target/sbom-gate.txt.
# It sets nothing but functions. The constants it reads (tolkGoFixed, tolkDist,
# tolkSbom, sbomRecordFile, scriptDir) and the arrays failures, sbomLog and
# sbomNoted are those of eds.sh. Tested by accessories/test/sbom-record-test.sh.
# Works with bash 3.2 (macOS): no associative arrays, no mapfile.
# ==============================================================================

# A Go release number: 1.26 or 1.26.9, nothing else
function goVersionOk() {
    local pattern='^[0-9]+\.[0-9]+(\.[0-9]+)?$'
    [[ "${1}" =~ ${pattern} ]]
}

# The first Go release number in a text, e.g. 1.26.8 in "go version go1.26.8 linux/amd64"
function goNumber() {
    local pattern='go([0-9]+\.[0-9]+(\.[0-9]+)?)'
    if [[ "${1}" =~ ${pattern} ]]; then
        echo "${BASH_REMATCH[1]}"
    fi
}

# True when both are Go release numbers and the first is the second or later. An empty or
# other text is false, so that an unreadable version never lets the gate pass or fail by chance.
# Compared in bash, number by number (a missing patch is 0): no sort -V, which not every sort has.
#   $1 = have, $2 = minimum
function versionAtLeast() {
    goVersionOk "${1}" && goVersionOk "${2}" || return 1
    local have=() min=() index
    IFS=. read -r -a have <<< "${1}"
    IFS=. read -r -a min <<< "${2}"
    for index in 0 1 2; do
        if [[ $((10#${have[index]:-0})) -gt $((10#${min[index]:-0})) ]]; then
            return 0
        elif [[ $((10#${have[index]:-0})) -lt $((10#${min[index]:-0})) ]]; then
            return 1
        fi
    done
    return 0
}

# The version of every Go standard library component of a CycloneDX file, one per line, without a
# leading go or v; "(no version)" for a component without one
function sbomStdlibRaw() {
    jq -r '.components[]? | select((.purl // "") | startswith("pkg:golang/stdlib@"))
        | ((.version // "") | sub("^(go|v)"; "")) | if . == "" then "(no version)" else . end' "${1}" 2> /dev/null
}

# The versions of sbomStdlibRaw which are Go release numbers (true) or are not (false)
#   $1 = file, $2 = true or false
function sbomStdlibWhich() {
    local raw version isGood
    raw=$(sbomStdlibRaw "${1}")
    [[ -n "${raw}" ]] || return 0
    while IFS= read -r version; do
        isGood=false
        goVersionOk "${version}" && isGood=true
        [[ "${isGood}" == "${2}" ]] && echo "${version}"
    done <<< "${raw}"
}

# The oldest Go release in a CycloneDX file; empty when there is none which can be read
function sbomStdlib() {
    local oldest="" version
    while IFS= read -r version; do
        if [[ -z "${oldest}" ]] || ! versionAtLeast "${version}" "${oldest}"; then
            oldest="${version}"
        fi
    done <<< "$(sbomStdlibWhich "${1}" true)"
    echo "${oldest}"
}

# The Go versions of a CycloneDX file which cannot be read, one per line
function sbomStdlibBad() {
    sbomStdlibWhich "${1}" false
}

# The number of Tolk binaries in the dist folder; the same pattern, tolk-*, as the flow gate of eds.sh
function tolkBinaryCount() {
    local count=0 file
    for file in "${tolkDist}"/tolk-*; do
        [[ -f "${file}" ]] && count=$((count + 1))
    done
    echo "${count}"
}

# Why the findings in the Go standard library do not fail the build: empty when they do, which is
# when the Go of the binaries is tolkGoFixed or later. The note does not decide by itself: a finding
# is recorded only when Grype lists a fix on the same Go line at or before tolkGoFixed (sbomSevere)
#   $1 = the SBOM of Tolk
function tolkNote() {
    local have
    have=$(sbomStdlib "${1}")
    if ! versionAtLeast "${have}" "${tolkGoFixed}"; then
        local rule="a finding is recorded only when Grype lists a fix on the same Go line, at or before ${tolkGoFixed}; any other still fails"
        echo "findings are recorded, not failing: the Go of the binaries is ${have:-unknown}; ${rule}"
    fi
}

# The findings of a Grype report per severity, e.g. "10 Critical, 45 High", or "no findings"
function sbomCounts() {
    jq -r '[.matches[].vulnerability.severity] as $s
        | ["Critical", "High", "Medium", "Low", "Negligible", "Unknown"]
        | map(. as $level | {level: $level, n: ($s | map(select(. == $level)) | length)})
        | map(select(.n > 0) | "\(.n) \(.level)")
        | if length == 0 then "no findings" else join(", ") end' "${1}"
}

# True when one of the fix versions (arguments; a leading go or v is dropped) is a Go release number
# at or before tolkGoFixed: the Go of tolkGoFixed has the fix. No version, a version after tolkGoFixed
# (1.27.0) or one which is no release number is false. The caller passes only the versions of the
# Go line of the finding (sbomSevere), as a fix on another line is not in the Go of tolkGoFixed.
function sbomFixedByTolkGo() {
    local version
    for version in "${@}"; do
        version="${version#go}"
        versionAtLeast "${tolkGoFixed}" "${version#v}" && return 0
    done
    return 1
}

# The High and Critical matches of a Grype report, one JSON object per line; the status is not 0
# when the report cannot be read as a list of matches (so that a bad report never counts as none)
#   $1 = report, $2 = all, stdlib or other.
# stdlib is a match in the Go standard library (the purl pkg:golang/stdlib@, not the name alone: an
# npm package or a Go module may be called stdlib) which lists a fix on the same Go line as its own
# version (1.26.x for 1.26.8; the purl version needs major and minor) at or before tolkGoFixed, and
# whose fix state is fixed (or absent): these are recorded, not counted. other is
# everything else, also a standard library match with no such fix (no fix, a fix only after
# tolkGoFixed, or only on another Go line): the new Go cannot remove it, so it keeps failing.
function sbomSevere() {
    if [[ "${2}" == all ]]; then
        jq -c '.matches[] | select(.vulnerability.severity == "Critical" or .vulnerability.severity == "High")' "${1}"
        return
    fi
    local rows kind versions json recorded wanted=false list=()
    rows=$(jq -r '.matches[]
        | select(.vulnerability.severity == "Critical" or .vulnerability.severity == "High")
        | ((.artifact.purl // "") | if startswith("pkg:golang/stdlib@") then sub("^pkg:golang/stdlib@"; "") else null end) as $own
        | ((($own // "") | sub("^(go|v)"; "") | split(".") | if length >= 2 then .[0:2] | join(".") else "" end) | if . == "" then "-" else . end) as $line
        | ((.vulnerability.fix.state // "fixed") == "fixed") as $isFixed
        | [(if $own != null then "stdlib" else "other" end),
           (((if $isFixed then (.vulnerability.fix.versions // []) else [] end) | map(tostring | gsub("[[:space:]]"; "") | sub("^(go|v)"; ""))
             | map(select(. == $line or startswith($line + "."))) | join(" ")) | if . == "" then "-" else . end),
           tojson] | join("\t")' "${1}") || return 1
    [[ "${2}" == stdlib ]] && wanted=true
    while IFS=$'\t' read -r kind versions json; do
        [[ -n "${kind}" ]] || continue
        recorded=false
        list=()
        # read -a splits on the space only and does not expand globs
        IFS=' ' read -r -a list <<< "${versions}"
        [[ "${kind}" == stdlib && "${versions}" != "-" ]] && sbomFixedByTolkGo "${list[@]}" && recorded=true
        [[ "${recorded}" == "${wanted}" ]] && echo "${json}"
    done <<< "${rows}"
    return 0
}

# True when a report is a Grype report which the functions above can read: a JSON object whose
# matches is a list of objects with a severity text and fix versions which are a list of texts, and
# every count and filter of the gate runs
function sbomReportOk() {
    jq -e '.matches | type == "array" and all(type == "object" and ((.vulnerability.severity | type) == "string")
        and (((.vulnerability.fix.versions // []) | type == "array" and all(type == "string"))))' "${1}" > /dev/null 2>&1 &&
        sbomCounts "${1}" > /dev/null 2>&1 && sbomSevere "${1}" all > /dev/null 2>&1 &&
        sbomSevere "${1}" stdlib > /dev/null 2>&1 && sbomSevere "${1}" other > /dev/null 2>&1
}

# The same, as lines of severity, id, package and fix, each once
function sbomSevereList() {
    sbomSevere "${1}" "${2}" | jq -r -s 'map("\(.vulnerability.severity)\t\(.vulnerability.id)\t\(.artifact.name) \(.artifact.version)\t\(
            if (.vulnerability.fix.versions | length) > 0 then "fixed in " + (.vulnerability.fix.versions | join(", ")) else "no fix" end)")
        | unique | .[]' | {
        if command -v column >/dev/null 2>&1; then
            column -t -s $'\t'
        else
            cat
        fi
    }
}

# The version line of a tool, or "not available"
#   $1 = label, $2... = the command
function sbomTool() {
    local label="${1}"
    shift
    if command -v "${1}" > /dev/null 2>&1; then
        echo "${label}: $("$@" 2>&1 | head -n 1)"
    else
        echo "${label}: not available"
    fi
}

# The SHA-256 of a file, or "not available"
function sbomHash() {
    if command -v sha256sum > /dev/null 2>&1; then
        sha256sum "${1}" | cut -d ' ' -f 1
    elif command -v shasum > /dev/null 2>&1; then
        shasum -a 256 "${1}" | cut -d ' ' -f 1
    else
        echo "not available"
    fi
}

# The commit of the checkout, and whether it has changes
function sbomCommit() {
    local commit
    if command -v git > /dev/null 2>&1 && commit=$(git -C "${scriptDir}" rev-parse HEAD 2> /dev/null) && [[ -n "${commit}" ]]; then
        [[ -n "$(git -C "${scriptDir}" status --porcelain 2> /dev/null)" ]] && commit+=" (dirty)"
        echo "commit: ${commit}"
    else
        echo "commit: unknown (not a git checkout)"
    fi
}

# The Tolk part of the record
#   $1 = the line of the Go of the host
function sbomRecordTolk() {
    local binaries hostNumber binariesNumber
    binaries=$(sbomStdlib "${tolkSbom}")
    echo "go (binaries): ${binaries:-unknown}"
    echo "Go standard library components: $(sbomStdlibRaw "${tolkSbom}" | grep -c .), Tolk binaries: $(tolkBinaryCount)"
    hostNumber=$(goNumber "${1}")
    binariesNumber=$(goNumber "go${binaries}")
    if [[ -n "${hostNumber}" && "${hostNumber}" != "${binariesNumber}" ]]; then
        echo "NOTE: the host Go and the Go of the binaries differ; the gate uses the binaries"
    fi
    echo "SHA256SUMS of the binaries which were scanned:"
    [[ -f "${tolkDist}/SHA256SUMS" ]] && sed 's/^/  /' "${tolkDist}/SHA256SUMS"
}

# The text of the record
#   $1 = true when Tolk was built and scanned in this run
function sbomRecordText() {
    local goHost db
    goHost=$(sbomTool "go (host)" go version)
    echo "SBOM gate record (a record, not an approval: nothing reads it)"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    sbomCommit
    echo "failed steps: ${#failures[@]}"
    [[ ${#failures[@]} -gt 0 ]] && printf '  %s\n' "${failures[@]}"
    sbomTool syft syft --version
    sbomTool grype grype --version
    echo "${goHost}"
    echo ".grype.yaml sha256: $(sbomHash "${scriptDir}/.grype.yaml")"
    if command -v grype > /dev/null 2>&1 && db=$(grype db status 2>&1); then
        echo "grype db:"
        echo "${db}" | sed 's/^/  /'
    else
        echo "grype db: not available"
    fi
    echo "scans:"
    [[ ${#sbomLog[@]} -gt 0 ]] && printf '  %s\n' "${sbomLog[@]}"
    if [[ "${1}" == true ]]; then
        sbomRecordTolk "${goHost}"
    else
        echo "Tolk (Go): not scanned, Tolk was not built in this run"
    fi
    [[ ${#sbomNoted[@]} -gt 0 ]] && printf '%s\n' "${sbomNoted[@]}"
    echo "Licences: not checked (waiting for the owner's allow list)"
}

# Writes target/sbom-gate.txt. It never fails: a record which cannot be written is a line, not a red build.
#   $1 = true when Tolk was built and scanned in this run
function sbomRecord() {
    local temp="${sbomRecordFile}.tmp"
    if mkdir -p "$(dirname "${sbomRecordFile}")" 2> /dev/null && sbomRecordText "${1}" > "${temp}" 2> /dev/null &&
        mv "${temp}" "${sbomRecordFile}" 2> /dev/null; then
        echo "  [..]   Record of this gate: ${sbomRecordFile#"${scriptDir}"/}"
    else
        rm -f "${temp}" 2> /dev/null
        echo "  [..]   the record ${sbomRecordFile#"${scriptDir}"/} could not be written"
    fi
    return 0
}
