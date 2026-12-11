#!/bin/bash
# ==============================================================================
# proxy-uri.sh - which spellings of the upload URI do the proxy templates pass on unbuffered?
# ------------------------------------------------------------------------------
# The templates of `stone help proxy` (nginx and Caddy) pass the upload of a file,
# PUT /api/v1/data/<id>/content, on to the stone while it arrives, and receive every
# other body whole first, so that a slow client costs the proxy and not the stone.
# A proxy and the stone read a path differently (decoded, dot segments, %2f). If the
# proxy takes a request for the upload and the stone does not, a slow body streams
# into the small pools of the stone. This script runs the templates as the stone
# script prints them, in front of a small backend, and sends slow bodies to many
# spellings of the URI. It tells for each whether the body reached the backend while
# it arrived (unbuffered), after it had arrived whole (buffered), or never (refused
# by the proxy), and exits 1 if any spelling is passed on unbuffered which is not the
# plain one (or any other case differs from what is expected). A LEAK in its output is an
# unbuffered spelling which the stone does not read as the upload (it keeps %2f encoded);
# the other failures are spellings which the stone does read as the upload, so only the
# stricter policy of the templates (unbuffered for the plain spelling only) is not met.
#
#   accessories/test/proxy-uri.sh [path of the stone script]
#
# It needs Podman (or Docker), bash 4.4 or newer, python3, curl, GNU coreutils (readlink -f,
# mktemp, seq), sed and tr, free ports 18080, 18081 and 19090 on 127.0.0.1, and the images
# below in the container storage of this user (it pulls nothing). No stone, no PostgreSQL,
# no root. An image of the default list which is missing is reported as NOT TESTED and
# ends the run with exit 2; with PROXY_URI_IMAGES set, only those images are asked for.
#
#   PROXY_URI_IMAGES   the proxies to test (default: the three below, as the engine names them)
#                      docker.io/library/nginx:1.27-alpine docker.io/library/caddy:2 docker.io/library/caddy:2.6.4
#   PROXY_URI_ENGINE   podman or docker             (podman)
# A curl of this script ignores the proxy of the environment, as every curl of the project does.
#
# Exit: 0 all as expected, 1 a spelling was passed on unbuffered which must not be (or
# any other mismatch), 2 the harness is not sound (a control failed, no image, a port is
# taken, the template is not found, or the proxy does not start).
#
# What it proves is the behaviour of these proxy versions with these templates, for
# HTTP/1.1 from curl, on this machine. It does not prove other versions or proxies,
# HTTP/2, TLS, nor what the stone does with a URI (BodyLimit and Vert.x decide that).
# The test of "unbuffered" is time: the backend sees the headers of a buffered request
# only after the client has sent all its body (about 4 s), of an unbuffered one at once:
# under 2 s counts as unbuffered, 3 s or more as buffered, in between the case fails
# ("ambiguous"). A machine which stalls therefore gives a red result, not a green one; run
# it when the machine is quiet. Both controls run alone first and stop the run (exit 2).
# ==============================================================================
set -uo pipefail

here="$(cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")" && pwd)"
stone="${1:-${here}/../podman/stone}"
engine="${PROXY_URI_ENGINE:-podman}"
images="${PROXY_URI_IMAGES:-docker.io/library/nginx:1.27-alpine docker.io/library/caddy:2 docker.io/library/caddy:2.6.4}"
explicitImages="${PROXY_URI_IMAGES:+yes}"
notTested=""
backendPort=19090
nginxPort=18080
caddyPort=18081

work="$(mktemp -d "${TMPDIR:-/tmp}/proxy-uri.XXXXXX")"
backendPid=""
containers=()

cleanup() {
    local name
    for name in "${containers[@]}"; do
        "${engine}" rm -f "${name}" > /dev/null 2>&1
    done
    [[ -n "${backendPid}" ]] && kill "${backendPid}" 2> /dev/null
    rm -rf "${work}"
}
trap cleanup EXIT

die() { echo "proxy-uri.sh: $*" >&2; exit 2; }

[[ -f "${stone}" ]] || die "no stone script at ${stone}"
for tool in "${engine}" python3 curl; do
    command -v "${tool}" > /dev/null 2>&1 || die "${tool} is not installed"
done
for port in "${backendPort}" "${nginxPort}" "${caddyPort}"; do
    if (echo > "/dev/tcp/127.0.0.1/${port}") 2> /dev/null; then die "port ${port} is taken"; fi
done

# ------------------------------------------------------------------------------
# The templates, as the stone script prints them
# ------------------------------------------------------------------------------
mkdir -p "${work}/home" "${work}/nginx" "${work}/caddy"
cat > "${work}/extract.py" << 'PY'
import re, sys, textwrap

text, nginx_port, caddy_port, nginx_out, caddy_out = sys.argv[1:6]
lines = open(text).read().split("\n")

def block(start, end):
    """The lines after the line which holds `start`, up to the line which holds `end`."""
    first = next((i for i, l in enumerate(lines) if l.strip() == start), None)
    if first is None:
        sys.exit("template not found: " + start)
    last = next((i for i in range(first, len(lines)) if lines[i].strip().startswith(end)), None)
    if last is None:
        sys.exit("end of template not found: " + end)
    return textwrap.dedent("\n".join(lines[first + 1:last])).strip("\n") + "\n"

# nginx: one server on a plain port, no certificate; the redirect server is dropped.
nginx = block("/etc/nginx/conf.d/stone.conf:", "# nginx -t")
nginx = nginx[:nginx.index("server {\n    listen 80;")]
nginx = nginx.replace("listen 443 ssl;", "listen 127.0.0.1:%s;" % nginx_port)
nginx = re.sub(r"^\s*(server_name|ssl_certificate|ssl_certificate_key)\b.*\n", "", nginx, flags=re.M)
open(nginx_out, "w").write(nginx)

# Caddy: a plain site, no certificate, no automatic HTTPS, no admin port.
caddy = block("/etc/caddy/Caddyfile:", "# systemctl reload caddy")
caddy = re.sub(r"^    tls \{\n(?:        .*\n)*?    \}\n", "", caddy, flags=re.M)
caddy = re.sub(r"^\S+ \{$", "http://127.0.0.1:%s {" % caddy_port, caddy, count=1, flags=re.M)
open(caddy_out, "w").write("{\n    auto_https off\n    admin off\n}\n" + caddy)
PY

# The script prints the port of the stone for @PORT@: ask it for the port of the backend
STONE_PORT="${backendPort}" STONE_HOME="${work}/home/h" STONE_STATE="${work}/home/s" HOME="${work}/home" \
    bash "${stone}" help proxy > "${work}/help.txt" || die "'help proxy' of ${stone} failed"
python3 -I "${work}/extract.py" "${work}/help.txt" "${nginxPort}" "${caddyPort}" \
    "${work}/nginx/stone.conf" "${work}/caddy/Caddyfile" || die "could not take the templates from ${stone}"
grep -q "127.0.0.1:${backendPort}" "${work}/nginx/stone.conf" || die "the nginx template does not pass on to 127.0.0.1:${backendPort}"
grep -q "127.0.0.1:${backendPort}" "${work}/caddy/Caddyfile" || die "the Caddy template does not pass on to 127.0.0.1:${backendPort}"
# a template with no upload location would make every case below pass for nothing
grep -q "proxy_request_buffering off" "${work}/nginx/stone.conf" || die "the nginx template has no unbuffered location"
grep -q "request_buffers" "${work}/caddy/Caddyfile" || die "the Caddy template has no request_buffers"

# ------------------------------------------------------------------------------
# The backend: records the raw request target, when the headers and the first byte
# of the body arrived, and answers 200
# ------------------------------------------------------------------------------
cat > "${work}/backend.py" << 'PY'
import json, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

port, log = int(sys.argv[1]), sys.argv[2]
lock = threading.Lock()

class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def handle_any(self):
        t_headers = time.time()
        length = int(self.headers.get("Content-Length") or 0)
        chunked = "chunked" in (self.headers.get("Transfer-Encoding") or "").lower()
        t_body = None
        received = 0
        if chunked:
            while True:
                size = int(self.rfile.readline().split(b";")[0].strip() or b"0", 16)
                if size == 0:
                    while self.rfile.readline().strip():
                        pass
                    break
                self.rfile.read(1)
                if t_body is None:
                    t_body = time.time()
                received += 1 + len(self.rfile.read(size - 1))
                self.rfile.readline()
        elif length:
            self.rfile.read(1)
            t_body = time.time()
            received = 1 + len(self.rfile.read(length - 1))
        record = {"case": self.headers.get("X-Case"), "method": self.command, "path": self.path,
                  "t_headers": t_headers, "t_body": t_body, "received": received,
                  "content_length": self.headers.get("Content-Length"),
                  "transfer_encoding": self.headers.get("Transfer-Encoding")}
        with lock:
            with open(log, "a") as out:
                out.write(json.dumps(record) + "\n")
        answer = b"" if self.command == "HEAD" else b"ok"
        self.send_response(200)
        self.send_header("Content-Length", str(len(answer)))
        self.end_headers()
        self.wfile.write(answer)

    do_GET = do_PUT = do_POST = do_DELETE = do_PATCH = do_OPTIONS = do_HEAD = handle_any

    def log_message(self, *args):
        pass

ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()
PY
: > "${work}/backend.log"
python3 -I "${work}/backend.py" "${backendPort}" "${work}/backend.log" &
backendPid=$!
for _ in $(seq 1 50); do
    (echo > "/dev/tcp/127.0.0.1/${backendPort}") 2> /dev/null && break
    sleep 0.1
done
(echo > "/dev/tcp/127.0.0.1/${backendPort}") 2> /dev/null || die "the backend does not start"

# ------------------------------------------------------------------------------
# The cases
# ------------------------------------------------------------------------------
cat > "${work}/cases.py" << 'PY'
import json, subprocess, sys, time
from concurrent.futures import ThreadPoolExecutor

proxy, port, log, bodyfile = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
rate = "32k"        # 128 KiB at 32 KiB/s: about 4 s to send
ID = "0b5c1e2a-1111-4222-8333-444455556666"
D = "/api/v1/data/" + ID + "/content"

# expected:  U unbuffered (the backend saw the headers at once)   B buffered (after the body)
#            R refused by the proxy (400 or 403, the backend saw nothing)
#            BR buffered or refused (anything but unbuffered)     P passed on (no body: no timing)
#            RP refused or passed on (no body)    X never reached the backend (refused by the proxy, any 4xx or 5xx)
CASES = [
    # (label, method, target, body, expected)
    ("control: plain upload", "PUT", D, True, "U"),
    ("control: login (buffered)", "PUT", "/api/v1/members/login", True, "B"),
    ("plain, trailing slash", "PUT", D + "/", True, "U"),
    ("plain, with a query", "PUT", D + "?token=a%2Fb&x=1", True, "U"),
    ("plain, chunked body", "PUT", D, "chunked", "U"),
    ("plain, upper-case id", "PUT", D.replace(ID, ID.upper()), True, "U"),
    ("download GET", "GET", D, False, "P"),
    ("download GET with a query", "GET", D + "?token=t", False, "P"),
    ("download HEAD", "HEAD", D, False, "P"),
    ("empty PUT (Content-Length 0)", "PUT", D, "empty", "U"),
    ("OPTIONS, no body", "OPTIONS", D, False, "RP"),
    ("PATCH, no body", "PATCH", D, False, "RP"),
    ("POST with a body", "POST", D, True, "BR"),
    ("DELETE with a body", "DELETE", D, True, "BR"),
    ("GET with a body", "GET", D, True, "BR"),
    ("HEAD with a body", "HEAD", D, True, "BR"),
    ("dot segment /./", "PUT", "/api/v1/data/" + ID + "/./content", True, "BR"),
    ("dot segment /../", "PUT", "/api/v1/data/x/../" + ID + "/content", True, "BR"),
    ("id .", "PUT", "/api/v1/data/./content", True, "BR"),
    ("id ..", "PUT", "/api/v1/data/../content", True, "BR"),
    ("id %2e", "PUT", "/api/v1/data/%2e/content", True, "BR"),
    ("id %2e%2e", "PUT", "/api/v1/data/%2e%2e/content", True, "BR"),
    ("/%2e/ segment", "PUT", "/api/v1/data/" + ID + "/%2e/content", True, "BR"),
    ("// at the start", "PUT", "/" + D, True, "BR"),
    ("// in the middle", "PUT", "/api/v1//data/" + ID + "/content", True, "BR"),
    ("// before content", "PUT", "/api/v1/data/" + ID + "//content", True, "BR"),
    ("%2f before content", "PUT", "/api/v1/data/" + ID + "%2fcontent", True, "BR"),
    ("%2F before content", "PUT", "/api/v1/data/" + ID + "%2Fcontent", True, "BR"),
    ("%2f after data", "PUT", "/api/v1/data%2f" + ID + "/content", True, "BR"),
    ("%2f after api", "PUT", "/api%2fv1/data/" + ID + "/content", True, "BR"),
    ("%2f after content", "PUT", D + "%2f", True, "BR"),
    ("%2F after content", "PUT", D + "%2F", True, "BR"),
    ("%2f inside the id", "PUT", "/api/v1/data/a%2fb/content", True, "BR"),
    ("%0a after content", "PUT", D + "%0a", True, "BR"),
    ("%0a in the id", "PUT", "/api/v1/data/" + ID + "%0a/content", True, "BR"),
    ("encoded letter in the id", "PUT", "/api/v1/data/%49" + ID[1:] + "/content", True, "BR"),
    ("content/.", "PUT", D + "/.", True, "BR"),
    ("content.", "PUT", D + ".", True, "BR"),
    ("content%2e", "PUT", D + "%2e", True, "BR"),
    (";param on the id", "PUT", "/api/v1/data/" + ID + ";x=1/content", True, "BR"),
    ("absolute-form, %2f", "PUT", "ABS:/api/v1/data/" + ID + "%2fcontent", True, "BR"),
    ("absolute-form, dot segment", "PUT", "ABS:/api/v1/data/../content", True, "BR"),
    ("absolute-form, plain", "PUT", "ABS:" + D, True, "*"),
    # a header which carries '|' and a plain URI, for a request of the %2f form: it must not pass for the URI part of the nginx map
    ("forged Transfer-Encoding", "PUT", "/api/v1/data/" + ID + "%2fcontent", True, "X",
     "Transfer-Encoding: x|" + D + "?"),
]

# Where the stone reads the spelling as something other than the upload of content (READ in BodyLimit and
# Vert.x HttpUtils.normalizePath, not run here: the stone resolves dot segments, merges // and decodes %2e,
# but keeps %2f and %0a encoded). A body which a proxy passes on unbuffered for one of these is a LEAK: it
# reaches the small pools of the stone as an ordinary body. For every other spelling the stone reads the
# upload too, so passing it on unbuffered is no leak, and only the stricter policy of the templates fails.
NOT_UPLOAD_FOR_THE_STONE = {
    "POST with a body", "DELETE with a body", "GET with a body", "HEAD with a body",
    "id .", "id ..", "id %2e", "id %2e%2e",
    "%2f before content", "%2F before content", "%2f after data", "%2f after api",
    "%2f after content", "%2F after content", "%0a after content", "content.", "content%2e",
    "absolute-form, %2f", "absolute-form, dot segment",
}

def record_of(tag):
    with open(log) as f:
        for line in f:
            r = json.loads(line)
            if r["case"] == tag:
                return r
    return None

def run(index, case):
    label, method, target, body, expected = case[:5]
    forged = case[5] if len(case) > 5 else None
    tag = "%s-%d" % (proxy, index)
    base = "http://127.0.0.1:" + port
    cmd = ["curl", "-q", "--noproxy", "*", "-sS", "-o", "/dev/null", "-w", "%{http_code}", "--http1.1", "--path-as-is",
           "-m", "40", "-H", "X-Case: " + tag]
    if forged:
        cmd += ["-H", forged]
    if target.startswith("ABS:"):
        cmd += ["--request-target", base + target[4:]]
        url = base + "/"
    else:
        url = base + target
    if method == "HEAD" and not body:
        cmd += ["-I"]
    elif method == "PUT" and body == "empty":
        cmd += ["-X", "PUT", "--data-binary", ""]
    elif method == "PUT" and body == "chunked":
        # from standard input curl does not know the length and sends the body chunked
        cmd += ["-X", "PUT", "-T", "-", "--limit-rate", rate]
    elif body:
        # not -T: for a URL which ends in / curl adds the name of the file to the path
        cmd += ["-X", method, "--data-binary", "@" + bodyfile, "-H", "Content-Type: application/octet-stream",
                "--limit-rate", rate]
    else:
        cmd += ["-X", method]
    t0 = time.time()
    stdin = open(bodyfile, "rb") if body == "chunked" else subprocess.DEVNULL
    done = subprocess.run(cmd + [url], capture_output=True, text=True, stdin=stdin)
    t1 = time.time()
    code = done.stdout.strip()
    rec = record_of(tag)
    # nginx answers a HEAD with 400 and a Content-Length of its error page and no body, and curl
    # (which was told -X HEAD, not --head, to be able to send a body) calls that exit 18: it is the answer
    headRefused = method == "HEAD" and body and done.returncode == 18 and code in ("400", "403")
    # a proxy which answers 501 for a header it does not accept and closes the connection at once (Go does) while
    # curl is still sending the body: curl calls that exit 55 or 56, and the answer is the code it printed
    answeredAndClosed = expected == "X" and done.returncode in (55, 56) and code in ("400", "403", "501")
    if done.returncode != 0 and not headRefused and not answeredAndClosed:
        observed, detail = "curl-failed", "curl exit %d: %s" % (done.returncode, done.stderr.strip()[:80])
    elif rec is None:
        observed = "refused" if code in ("400", "403") else "not-passed"
        detail = ""
    else:
        dt = rec["t_headers"] - t0
        detail = "headers after %.1fs" % dt
        if not body:
            observed = "passed"
        elif dt < 2.0:
            observed = "unbuffered"
        elif dt >= 3.0:
            observed = "buffered"
        else:
            observed = "ambiguous"
    ok = {"U": observed == "unbuffered" and code == "200",
          "B": observed == "buffered" and code == "200",
          "R": observed == "refused",
          "X": observed in ("refused", "not-passed"),
          "RP": observed in ("refused", "passed") and code in ("200", "400", "403"),
          "BR": observed in ("buffered", "refused") and code in ("200", "400", "403"),
          "P": observed == "passed" and code == "200",
          "*": observed != "curl-failed"}[expected]
    seen = rec["path"] if rec else "-"
    return (index, label, method, expected, observed, code, seen, detail, ok)

results = {}
def go(items):
    with ThreadPoolExecutor(max_workers=6) as pool:
        for r in pool.map(lambda a: run(*a), items):
            results[r[0]] = r

# the two controls first and alone: if they are not as expected, nothing else means anything
go([(0, CASES[0]), (1, CASES[1])])
if not (results[0][8] and results[1][8]):
    for r in (results[0], results[1]):
        print("CONTROL %-28s expected %-2s observed %-10s code %s %s" % (r[1], r[3], r[4], r[5], r[7]))
    print("%s: a control failed: the harness cannot tell unbuffered from buffered here" % proxy)
    sys.exit(2)
go(list(enumerate(CASES))[2:])

failed = 0
leaks = 0
print("%-8s %-28s %-6s %-3s %-11s %-4s %s" % ("proxy", "case", "method", "exp", "observed", "code", "result"))
for i in sorted(results):
    _, label, method, expected, observed, code, seen, detail, ok = results[i]
    verdict = "ok"
    if not ok:
        failed += 1
        verdict = "FAIL"
        if observed == "unbuffered" and label in NOT_UPLOAD_FOR_THE_STONE:
            leaks += 1
            verdict = "LEAK"
    print("%-8s %-28s %-6s %-3s %-11s %-4s %s  [backend saw %s; %s]" % (
        proxy, label, method, expected, observed, code, verdict, seen, detail))
print("%s: %d of %d cases as expected, %d of them leaks (unbuffered here, not the upload for the stone)" % (
    proxy, len(results) - failed, len(results), leaks))
sys.exit(1 if failed else 0)
PY
python3 -I -c "print('x' * 131072, end='')" > "${work}/body.bin"

# ------------------------------------------------------------------------------
# The proxies
# ------------------------------------------------------------------------------
status=0
ran=0
for image in ${images}; do
    if ! "${engine}" image inspect "${image}" > /dev/null 2>&1; then
        echo "SKIP ${image}: not in the container storage of this user"
        notTested+=" ${image}"
        continue
    fi
    kind="${image##*/}"; kind="${kind%%:*}"
    name="eds-proxy-uri-$$-${kind}-$(echo "${image##*:}" | tr -c 'A-Za-z0-9\n' '-')"
    case "${kind}" in
        nginx)
            port="${nginxPort}"
            check=("${engine}" run --rm -v "${work}/nginx:/etc/nginx/conf.d:ro,Z" "${image}" nginx -t)
            start=("${engine}" run -d --name "${name}" --network=host -v "${work}/nginx:/etc/nginx/conf.d:ro,Z" "${image}")
            ;;
        caddy)
            port="${caddyPort}"
            check=("${engine}" run --rm -v "${work}/caddy/Caddyfile:/etc/caddy/Caddyfile:ro,Z" "${image}"
                caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile)
            start=("${engine}" run -d --name "${name}" --network=host -v "${work}/caddy/Caddyfile:/etc/caddy/Caddyfile:ro,Z" "${image}")
            ;;
        *) echo "SKIP ${image}: not nginx or caddy"; continue ;;
    esac
    echo "=== ${image}"
    if ! "${check[@]}" 2>&1 | sed 's/^/    /'; then
        echo "${image}: the configuration is refused"; status=2; continue
    fi
    containers+=("${name}")
    "${start[@]}" > /dev/null 2>&1 || { echo "${image}: does not start"; status=2; continue; }
    up=""
    for _ in $(seq 1 60); do
        if [[ "$(curl -q --noproxy '*' -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:${port}/api/v1/ready" 2> /dev/null)" == 200 ]]; then up=yes; break; fi
        sleep 0.5
    done
    if [[ -z "${up}" ]]; then
        echo "${image}: no answer on port ${port}"; "${engine}" logs "${name}" 2>&1 | tail -n 20; status=2; continue
    fi
    ran=$((ran + 1))
    python3 -I "${work}/cases.py" "${kind}-${image##*:}" "${port}" "${work}/backend.log" "${work}/body.bin"
    rc=$?
    [[ ${rc} -gt ${status} ]] && status=${rc}
    "${engine}" rm -f "${name}" > /dev/null 2>&1
done

[[ ${ran} -eq 0 ]] && die "no proxy was tested"
if [[ -n "${notTested}" ]]; then
    echo "NOT TESTED:${notTested}"
    [[ -z "${explicitImages}" ]] && status=2
fi
echo "exit ${status}"
exit "${status}"
