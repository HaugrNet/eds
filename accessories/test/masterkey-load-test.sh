#!/bin/bash
# ==============================================================================
# masterkey-load-test.sh - tests of 'masterkey load' of eds.sh and of stone
# ------------------------------------------------------------------------------
# Runs the real scripts with a fake curl, which records its arguments and what
# it gets through stdin, and a fake podman: no stone and no container is used.
# The secrets must be in the request and in nothing which others can read: the
# arguments of a program, or the output.
#
#   bash accessories/test/masterkey-load-test.sh
#
# MASTERKEY_TEST_EDS and MASTERKEY_TEST_STONE name other copies of the scripts.
# Exit 0 when every case passes, 1 otherwise. It needs bash and the tools of a
# normal shell.
# ==============================================================================

root="$(cd "$(dirname "$(readlink -f "$0")")/../.." && pwd)"
eds="${MASTERKEY_TEST_EDS:-${root}/eds.sh}"
stone="${MASTERKEY_TEST_STONE:-${root}/accessories/podman/stone}"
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

# has TEXT FILE: prints yes or no
function has() {
    if grep -qF -- "${1}" "${2}" 2> /dev/null; then echo yes; else echo no; fi
}

mkdir -p "${tmp}/bin"
cat > "${tmp}/bin/curl" <<'FAKE'
#!/bin/bash
printf '%s\n' "$@" >> "${FAKE_DIR}/arguments"
case "$*" in
    */masterKey*) cat > "${FAKE_DIR}/stdin"; echo '{"returnCode":200,"returnMessage":"Unlocked."}' ;;
    *) echo '{"returnCode":200,"version":"2.0.0"}' ;;
esac
FAKE
cat > "${tmp}/bin/podman" <<'FAKE'
#!/bin/bash
[[ "$*" == *State.Running* ]] && echo true
exit 0
FAKE
chmod +x "${tmp}/bin/curl" "${tmp}/bin/podman"

export PATH="${tmp}/bin:${PATH}" FAKE_DIR="${tmp}" STONE_HOME="${tmp}" STONE_STATE="${tmp}/state" EDS_MASTERKEY_FILE="${tmp}/masterkey"
export EDS_ADMIN_ACCOUNT="admin" EDS_ADMIN_PASSPHRASE="a passphrase of the test" EDS_CLAIM_CODE="none"
current="the current secret of the test"
next="the next secret of the test"

# load SCRIPT [OPTION]: runs 'masterkey load' with fresh records; the status is in status
function load() {
    rm -f "${tmp}/arguments" "${tmp}/stdin"
    bash "${1}" masterkey load "${@:2}" > "${tmp}/output" 2>&1 < /dev/null
    status=$?
}

# secretFree NAME: neither secret, as it is or in Base64, is in the arguments or the output
function secretFree() {
    local secret file
    for file in arguments output; do
        for secret in "${current}" "${next}"; do
            check "${1}: no secret in the ${file}" "no no" \
                "$(has "${secret}" "${tmp}/${file}") $(has "$(printf '%s' "${secret}" | base64 -w0)" "${tmp}/${file}")"
        done
    done
}

for script in "${eds}" "${stone}"; do
    name="${script##*/}"
    echo "${name} masterkey load"
    printf '%s' "${current}" > "${tmp}/masterkey"
    printf '%s' "${next}" > "${tmp}/masterkey.next"
    sent="\"secret\":\"$(printf '%s' "${current}" | base64 -w0)\""
    sentNext="\"nextSecret\":\"$(printf '%s' "${next}" | base64 -w0)\""

    load "${script}"
    check "${name}, without --next: status" 0 "${status}"
    check "${name}, without --next: the secret is sent" yes "$(has "${sent}" "${tmp}/stdin")"
    check "${name}, without --next: no next secret is sent" no "$(has nextSecret "${tmp}/stdin")"
    secretFree "${name}, without --next"

    load "${script}" --next
    check "${name}, --next: status" 0 "${status}"
    check "${name}, --next: the secret is sent" yes "$(has "${sent}" "${tmp}/stdin")"
    check "${name}, --next: the next secret is sent" yes "$(has "${sentNext}" "${tmp}/stdin")"
    secretFree "${name}, --next"

    load "${script}" --other
    check "${name}, an unknown option: status" 1 "${status}"
    check "${name}, an unknown option: nothing is sent" no "$([[ -e "${tmp}/stdin" ]] && echo yes || echo no)"

    load "${script}" --next extra
    check "${name}, --next and an unknown option: status" 1 "${status}"
    check "${name}, --next and an unknown option: names the unknown one" yes "$(has "Unknown option: extra" "${tmp}/output")"
    check "${name}, --next and an unknown option: nothing is sent" no "$([[ -e "${tmp}/stdin" ]] && echo yes || echo no)"

    load "${script}" --next --next
    check "${name}, --next twice is --next: status" 0 "${status}"
    check "${name}, --next twice is --next: the next secret is sent" yes "$(has "${sentNext}" "${tmp}/stdin")"

    : > "${tmp}/masterkey.next"
    load "${script}" --next
    check "${name}, --next with an empty file: status" 1 "${status}"
    check "${name}, --next with an empty file: says which" yes "$(has "${tmp}/masterkey.next" "${tmp}/output")"
    check "${name}, --next with an empty file: nothing is sent" no "$([[ -e "${tmp}/stdin" ]] && echo yes || echo no)"
done

echo
echo "${passed} passed, ${failed} failed"
[[ "${failed}" -eq 0 ]]
