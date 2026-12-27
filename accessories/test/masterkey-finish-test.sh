#!/bin/bash
# ==============================================================================
# masterkey-finish-test.sh - tests of 'masterkey finish' of eds.sh and of stone
# ------------------------------------------------------------------------------
# Runs the real scripts on MasterKey files of the test: an option which is not
# known is named, and changes no file; --yes makes the next one the MasterKey.
#
#   bash accessories/test/masterkey-finish-test.sh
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

mkdir -p "${tmp}/bin"
printf '#!/bin/bash\nexit 0\n' > "${tmp}/bin/podman"
chmod +x "${tmp}/bin/podman"
export PATH="${tmp}/bin:${PATH}" STONE_HOME="${tmp}" STONE_STATE="${tmp}/state" EDS_MASTERKEY_FILE="${tmp}/masterkey"

# finish SCRIPT [OPTION...]: runs 'masterkey finish' on fresh files; the status is in status, the files in files
function finish() {
    rm -f "${tmp}"/masterkey*
    printf 'current' > "${tmp}/masterkey"
    printf 'next' > "${tmp}/masterkey.next"
    bash "${1}" masterkey finish "${@:2}" > "${tmp}/output" 2>&1 < /dev/null
    status=$?
    files="$(cd "${tmp}" && for file in masterkey*; do printf '%s=%s ' "${file}" "$(cat "${file}")"; done)"
}

for script in "${eds}" "${stone}"; do
    name="${script##*/}"
    echo "${name} masterkey finish"

    for options in "--yes extra" "extra --yes" "extra"; do
        # shellcheck disable=SC2086
        finish "${script}" ${options}
        check "${name}, ${options}: status" 1 "${status}"
        check "${name}, ${options}: names the unknown one" "Unknown option: extra" "$(head -1 "${tmp}/output")"
        check "${name}, ${options}: no file is changed" "masterkey=current masterkey.next=next " "${files}"
    done

    finish "${script}" --yes
    check "${name}, --yes: status" 0 "${status}"
    check "${name}, --yes: the next one is the MasterKey" "masterkey=next masterkey.retired=current " "${files}"
done

echo
echo "${passed} passed, ${failed} failed"
[[ "${failed}" -eq 0 ]]
