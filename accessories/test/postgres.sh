#!/bin/bash
# ==============================================================================
# postgres.sh - the PostgreSQL container of the integration and load tests
# ------------------------------------------------------------------------------
# Starts and stops a throw-away PostgreSQL for the Maven profiles `it` and
# `load` (see RUNNING.md, "Long-running tests"). You rarely run it yourself:
# the profiles do. It works with Podman, or Docker if there is no Podman.
#
#   postgres.sh start    removes an earlier container of the same name, starts a
#                        new one and waits until it accepts connections
#   postgres.sh restart  restarts the server in the container, with its data
#   postgres.sh stop     removes the container and its anonymous data volume (rm -fv)
#   postgres.sh status   says whether it runs
#
# The database listens on 127.0.0.1 only. Its user, password and database are
# fixed, as it holds nothing but test data and is gone when the run ends:
#
#   jdbc:postgresql://127.0.0.1:55432/eds_it   user eds_it   password eds_it
#
# Settings, in the environment:
#   EDS_IT_PG_PORT       the port on this host           (55432)
#   EDS_IT_PG_NAME       the container's name            (eds-it-pg)
#   EDS_IT_PG_IMAGE      the image                       (docker.io/library/postgres:18)
#   EDS_IT_PG_ENGINE     podman or docker                (podman if it exists)
#   EDS_CONTAINER_STORE  where Podman keeps its storage (<project>/.containers, see
#                        accessories/podman/container-store.sh; "default" = Podman's own)
#   EDS_IT_PG_SKIP=true  do nothing: use a PostgreSQL you started yourself
#                        (its user must be allowed to create the extension pgrowlocks)
# ==============================================================================
set -euo pipefail

port="${EDS_IT_PG_PORT:-55432}"
name="${EDS_IT_PG_NAME:-eds-it-pg}"
image="${EDS_IT_PG_IMAGE:-docker.io/library/postgres:18}"
user="eds_it"
# The test classes run in eight processes at once, each with a pool of its own of up to 60 connections: the 100 of the image are too few.
connections=500

if [[ "${EDS_IT_PG_SKIP:-false}" == true ]]; then
    echo "postgres.sh: EDS_IT_PG_SKIP=true, using the PostgreSQL on port ${port} as it is"
    exit 0
fi

engine="${EDS_IT_PG_ENGINE:-}"
if [[ -z "${engine}" ]]; then
    if command -v podman >/dev/null 2>&1; then
        engine=podman
    elif command -v docker >/dev/null 2>&1; then
        engine=docker
    else
        echo "postgres.sh: neither podman nor docker is installed" >&2
        exit 1
    fi
fi

if [[ "${engine}" == podman ]]; then
    # The image and the container live in .containers of the project, not in ~/.local
    # shellcheck source=../podman/container-store.sh
    source "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")/../podman/container-store.sh"
fi

await_answers() {
    # The image starts a server for its set-up first, then restarts it, so
    # pg_isready alone answers too early: ask for a real answer, twice in a row
    local tries=0 ok=0
    while ((tries < 120)); do
        if "${engine}" exec "${name}" psql -U "${user}" -d "${user}" -tAc 'select 1' >/dev/null 2>&1; then
            ((ok++)) || true
            ((ok >= 2)) && break
        else
            ok=0
        fi
        sleep 1
        ((tries++)) || true
    done
    if ((ok < 2)); then
        echo "postgres.sh: ${name} did not accept connections within two minutes" >&2
        "${engine}" logs "${name}" 2>&1 | tail -20 >&2 || true
        "${engine}" rm -fv "${name}" >/dev/null 2>&1 || true
        exit 1
    fi
    echo "postgres.sh: ${name} is ready, jdbc:postgresql://127.0.0.1:${port}/${user}"
}

start() {
    "${engine}" rm -fv "${name}" >/dev/null 2>&1 || true
    # The container which was removed just before (the build starts one for each module) may still hold the
    # port for a moment: its network helper lets go of it after the container is gone.
    local waited=0
    while ((waited < 30)) && (exec 3<>"/dev/tcp/127.0.0.1/${port}") 2>/dev/null; do
        sleep 1
        ((waited++)) || true
    done
    "${engine}" run -d --name "${name}" \
        -p "127.0.0.1:${port}:5432" \
        -e POSTGRES_USER="${user}" -e POSTGRES_PASSWORD="${user}" -e POSTGRES_DB="${user}" \
        "${image}" -c max_connections="${connections}" >/dev/null
    await_answers
}

restart() {
    "${engine}" restart "${name}" >/dev/null
    await_answers
}

case "${1:-}" in
    start) start ;;
    restart) restart ;;
    stop)
        "${engine}" rm -fv "${name}" >/dev/null 2>&1 || true
        echo "postgres.sh: ${name} removed"
        ;;
    status)
        if [[ "$("${engine}" inspect -f '{{.State.Running}}' "${name}" 2>/dev/null || true)" == true ]]; then
            echo "postgres.sh: ${name} runs on port ${port}"
        else
            echo "postgres.sh: ${name} does not run"
            exit 1
        fi
        ;;
    *)
        echo "usage: postgres.sh start | restart | stop | status" >&2
        exit 2
        ;;
esac
