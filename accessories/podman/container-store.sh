#!/bin/bash
# ==============================================================================
# container-store.sh - keeps the container storage of EDS inside the project
# ------------------------------------------------------------------------------
# Source it (eds.sh and accessories/test/postgres.sh do): it points Podman at a
# storage of its own in the folder .containers of the project, instead of
# ~/.local/share/containers, so everything the build and the tests pull and
# build (images, containers, layers) can be removed with the project.
#
#   EDS_CONTAINER_STORE   the folder (<project>/.containers); set to "default"
#                         to leave Podman's own storage as it is
#
# Remove it with `accessories/podman/container-store.sh clean`, never with rm:
# the layers belong to sub-UIDs of the user, which only `podman unshare` may
# delete. Run directly, the script takes `clean` (remove all) or `where`.
# ==============================================================================

edsContainerStore() {
    local root store
    root="$(cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")/../.." && pwd)"
    store="${EDS_CONTAINER_STORE:-${root}/.containers}"
    [[ "${store}" == default ]] && return 0
    mkdir -p "${store}/storage"
    # The runroot holds what only lives until the next boot: it must not survive it
    local run="${XDG_RUNTIME_DIR:-/tmp}/eds-containers-$(id -u)"
    mkdir -p "${run}"
    printf '[storage]\ndriver = "overlay"\ngraphroot = "%s/storage"\nrunroot = "%s"\n' "${store}" "${run}" > "${store}/storage.conf"
    export CONTAINERS_STORAGE_CONF="${store}/storage.conf"
    EDS_CONTAINER_STORE_DIR="${store}"
}

if [[ "${BASH_SOURCE[0]}" == "${0}" ]]; then
    set -euo pipefail
    edsContainerStore
    case "${1:-where}" in
        where) echo "${EDS_CONTAINER_STORE_DIR:-the own storage of Podman}" ;;
        clean)
            [[ -n "${EDS_CONTAINER_STORE_DIR:-}" ]] || { echo "container-store.sh: nothing to clean" >&2; exit 1; }
            podman system reset --force >/dev/null 2>&1 || true
            # Inside the user namespace the folder overlay is a mount point: its content goes there, the
            # empty folders afterwards
            podman unshare rm -rf "${EDS_CONTAINER_STORE_DIR}" 2>/dev/null || true
            rm -rf "${EDS_CONTAINER_STORE_DIR}"
            echo "container-store.sh: ${EDS_CONTAINER_STORE_DIR} removed"
            ;;
        *) echo "usage: container-store.sh where | clean" >&2; exit 2 ;;
    esac
else
    edsContainerStore
fi
