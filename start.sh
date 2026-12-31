#!/usr/bin/env bash
#
# Pramaan Next — local startup helper.
# Bash / Git Bash (MINGW64) compatible. Run from anywhere:
#     ./start.sh
#
# Starts the backend (:8080) and frontend (:5173) in the background. Output goes
# to backend.log / frontend.log (containers: containers.log) in the repo root and
# is streamed to this terminal. On exit (Ctrl+C) it stops only the processes and
# containers THIS script started; containers and volumes are never removed.
# Containers run on Podman (podman compose -> podman-compose).

set -u

# --- resolve repo root (this script's directory) ---------------------------
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

BACKEND_DIR="$SCRIPT_DIR/backend-java"
FRONTEND_DIR="$SCRIPT_DIR/frontend-react"
BACKEND_LOG="$SCRIPT_DIR/backend.log"
FRONTEND_LOG="$SCRIPT_DIR/frontend.log"
CONTAINERS_LOG="$SCRIPT_DIR/containers.log"
COMPOSE_FILE_NAME="podman-compose.yml"
export PODMAN_COMPOSE_PROVIDER=podman-compose
export PODMAN_COMPOSE_WARNING_LOGS=false

COMPOSE_PG_HOST_PORT=5433          # podman-compose.yml: postgres  ports 5433:5432
BACKEND_PORT=8080
FRONTEND_PORT=5173
BACKEND_URL="http://localhost:$BACKEND_PORT"
FRONTEND_URL="http://localhost:$FRONTEND_PORT"

# Liveness monitor tuning. The captured $! is unreliable on MINGW64 (mvnw.cmd /
# npm launch the real JVM/Node through a shim that exits after hand-off), so
# after startup we watch the *ports*, not the PID. Only shut down after this
# many consecutive failed polls, to ride out a single slow response.
MONITOR_INTERVAL=5
MONITOR_GRACE_FAILS=3

# Storage service names exactly as defined in podman-compose.yml.
# (No redis in this compose file.)
STORAGE_SERVICES=(postgres pgvector minio)

# Heavy LIVE-mode POC services — the compose `poc` profile. Option D starts them
# by default (full demo), leaving out what the Podman machine has no memory for. L
# always starts just STORAGE_SERVICES. Plain `podman compose up -d` stays core-only.
POC_SERVICES=(aerospike nginx aurora-mysql yugabytedb oracle rhel rhel8)
POC_SKIPPED=()             # left out because the Podman machine is too small for them
POC_ENABLED="yes"
[[ "${WITHOUT_POC:-}" == "1" ]] && POC_ENABLED=""
POC_WAIT_TIMEOUT=300       # oracle / yugabyte need 1–2 min; generous per-service cap

PROFILE_ARGS=()            # set to (--profile poc) only when POC services are started
PREDEFINED_MODE="SIMULATED"  # becomes LIVE only when every POC service is up and healthy
CONTAINER_LINE=""             # banner text for the services actually running

# Set PRAMAAN_START_DRYRUN=1 to print the commands each mode would run and exit
# without starting anything (used by the focused test).
DRYRUN="${PRAMAAN_START_DRYRUN:-}"

# --- state: what we started (for cleanup) ---------------------------------
BACKEND_PID=""
FRONTEND_PID=""
STARTED_COMPOSE=""        # non-empty => we ran `podman compose up`
COMPOSE_SERVICES=()       # services we brought up

# --- demo mode ----------------------------------------------------------
# Resolved once, up front (env var or interactive prompt), then exported so the
# backend JVM inherits it. Never left implicit.
DEMO_MODE_ON="no"          # "yes" | "no" — for terminal output
DEMO_SEED_STATUS=""        # "" | "ok" | "failed"
DEMO_SEED_DETAIL=""        # human-readable seed summary
RUN_SINCE="$(date -u -d '-5 sec' +%Y-%m-%dT%H:%M:%SZ)"   # container logs from this run only

# --- helpers -------------------------------------------------------------
have() { command -v "$1" >/dev/null 2>&1; }

compose() {
  podman compose -f "$COMPOSE_FILE_NAME" "$@"
}

# Host ports published by each service (keep in step with podman-compose.yml).
ports_of() {
  case "$1" in
    postgres)     echo "$COMPOSE_PG_HOST_PORT" ;;
    pgvector)     echo "5434" ;;
    minio)        echo "9000 9001" ;;
    aerospike)    echo "3000 3001 3002" ;;
    nginx)        echo "8081" ;;
    aurora-mysql) echo "3307" ;;
    yugabytedb)   echo "5435" ;;
    oracle)       echo "1521" ;;
    rhel)         echo "2222" ;;
    rhel8)        echo "2223" ;;
  esac
}

port_open() {
  # $1 host, $2 port — returns 0 if a TCP connect succeeds
  (exec 3<>"/dev/tcp/$1/$2") >/dev/null 2>&1 && { exec 3>&- 3<&-; return 0; }
  return 1
}

http_ok() {
  # $1 url — returns 0 if it answers (any HTTP status) within a short timeout
  curl -s -o /dev/null --max-time 4 "$1" 2>/dev/null
}

pids_on_port() {
  # Print the PID(s) LISTENING on the given local port. Windows `netstat`
  # (what Git Bash sees) columns: Proto  Local  Foreign  State  PID.
  local port="$1"
  have netstat || return 0
  netstat -ano 2>/dev/null \
    | grep -E "[:.]${port}[[:space:]]+[^[:space:]]+[[:space:]]+LISTENING[[:space:]]" \
    | awk '{print $NF}' \
    | grep -E '^[0-9]+$' \
    | sort -u
}

kill_pid() {
  # Force-kill one PID and its children. Git Bash process trees are not native
  # Linux, so prefer Windows taskkill //T.
  local pid="$1"
  [[ -z "$pid" ]] && return 0
  if have taskkill; then
    taskkill //PID "$pid" //T //F >/dev/null 2>&1 && return 0
  fi
  kill "$pid" 2>/dev/null
  sleep 1
  kill -9 "$pid" 2>/dev/null || true
}

# $@ ports — exit, listing every one held by another container or process.
# Ports held by our own pramaan-* containers are fine (compose reuses them).
# A leftover backend/frontend from an earlier run is caught here too: without
# this, wait_for_http would happily report success against the OLD process.
require_ports_free() {
  [[ -n "$DRYRUN" ]] && { echo "[dry-run] would check ports are free: $*"; return 0; }
  local port name p holder pid pname held="" conflicts=""
  if have podman && podman info >/dev/null 2>&1; then
    for name in $(podman ps --format '{{.Names}}' | tr -d '\r'); do
      for p in $(podman port "$name" 2>/dev/null | tr -d '\r' | sed -n 's/.*:\([0-9][0-9]*\)$/\1/p'); do
        held+="$p $name"$'\n'
      done
    done
  fi
  for port in "$@"; do
    holder="$(awk -v p="$port" '$1 == p { print $2; exit }' <<< "$held")"
    if [[ -n "$holder" ]]; then
      [[ "$holder" == pramaan-* ]] && continue
      conflicts+="    :$port  container $holder  (free it: podman stop $holder)"$'\n'
      continue
    fi
    for pid in $(pids_on_port "$port"); do
      pname="$(tasklist //FI "PID eq $pid" //FO CSV //NH 2>/dev/null | head -1 | cut -d'"' -f2)"
      conflicts+="    :$port  process ${pname:-unknown} pid $pid  (free it: taskkill //PID $pid //T //F)"$'\n'
    done
  done
  [[ -z "$conflicts" ]] && return 0
  printf '\nERROR: needed port(s) already in use — nothing was started:\n%s' "$conflicts" >&2
  exit 1
}

# Print a log file / container log to the terminal with a [label] prefix. Both
# followers end on their own: tail with this script, `logs -f` with the container.
follow_file() {
  tail -n +1 -F --pid=$$ "$2" 2>/dev/null | sed -u "s/^/[$1] /" &
}

follow_container() {
  podman logs -f --since "$RUN_SINCE" "pramaan-$1" 2>&1 | sed -u "s/^/[$1] /" | tee -a "$CONTAINERS_LOG" &
}

follow_containers() {
  local svc
  : > "$CONTAINERS_LOG"
  for svc in "${COMPOSE_SERVICES[@]}"; do follow_container "$svc"; done
}

stop_service() {
  # $1 label, $2 captured-pid (may be a stale shim), $3 port
  local label="$1" pid="$2" port="$3" killed=""
  if [[ -n "$pid" ]] && kill -0 "$pid" 2>/dev/null; then
    echo "  $label (pid $pid)"
    kill_pid "$pid"
    killed=1
  fi
  # The captured $! is often the mvnw/npm shim, already gone — find and kill
  # whatever is actually listening on the port.
  local real
  for real in $(pids_on_port "$port"); do
    echo "  $label — killing pid $real listening on :$port"
    kill_pid "$real"
    killed=1
  done
  [[ -z "$killed" ]] && echo "  $label — nothing to stop on :$port"
}

wait_for_port() {
  local host="$1" port="$2" name="$3" timeout="${4:-90}" waited=0
  echo "Waiting for $name ($host:$port, up to ${timeout}s)..."
  while (( waited < timeout )); do
    if port_open "$host" "$port"; then
      echo "  $name is accepting connections."
      return 0
    fi
    sleep 2; waited=$((waited + 2))
  done
  echo "  ERROR: $name did not come up within ${timeout}s." >&2
  return 1
}

wait_for_container_healthy() {
  local container="$1" name="$2" timeout="${3:-120}" waited=0
  echo "Waiting for $name container '$container' to become healthy (up to ${timeout}s)..."
  while (( waited < timeout )); do
    local status=""
    status=$(podman inspect --format '{{.State.Health.Status}}' "$container" 2>/dev/null | tr -d '\r')
    if [[ "$(podman inspect --format '{{.State.Status}}' "$container" 2>/dev/null | tr -d '\r')" == "exited" ]]; then
      echo "  ERROR: $name stopped (see containers.log)." >&2
      return 1
    fi
    if [[ "$status" == "healthy" ]]; then
      echo "  $name is healthy."
      return 0
    fi
    sleep 2; waited=$((waited + 2))
  done
  echo "  ERROR: $name did not become healthy within ${timeout}s (last status: ${status:-unknown})." >&2
  return 1
}

# Postgres accepting a TCP connection isn't the same as Postgres accepting
# queries — pg_isready is the actual readiness check (same one backend-java's
# run-local.sh and the postgres service's own healthcheck use), so this is the
# one source of truth for "is Postgres actually ready" across every path.
wait_for_postgres_ready() {
  local container="$1" name="$2" timeout="${3:-120}" waited=0
  echo "Waiting for $name ($container) to accept connections..."
  while (( waited < timeout )); do
    if podman exec "$container" pg_isready -U pramaan -d pramaan >/dev/null 2>&1; then
      echo "  $name is accepting connections."
      return 0
    fi
    sleep 2; waited=$((waited + 2))
  done
  echo "  ERROR: $name did not become ready within ${timeout}s." >&2
  return 1
}

wait_for_http() {
  local url="$1" name="$2" timeout="${3:-120}" waited=0
  echo "Waiting for $name ($url, up to ${timeout}s)..."
  # Note: we do NOT bail on "$! is dead" here — on MINGW64 the captured PID is
  # frequently the mvnw/npm shim, which exits well before the real server binds
  # the port. Rely on the timeout instead; the log shows a genuine crash.
  while (( waited < timeout )); do
    if curl -sf -o /dev/null "$url" 2>/dev/null; then
      echo "  $name is up."
      return 0
    fi
    sleep 2; waited=$((waited + 2))
  done
  echo "  ERROR: $name did not answer within ${timeout}s (still starting? check the log)." >&2
  return 1
}

# --- cleanup: only touch what we started ---------------------------------
CLEANED=""
cleanup() {
  trap '' INT TERM   # a second Ctrl+C must not abort the shutdown half-way
  [[ -n "$CLEANED" ]] && return 0
  CLEANED=1
  [[ -n "$DRYRUN" ]] && return 0
  [[ -z "$BACKEND_PID$FRONTEND_PID$STARTED_COMPOSE" ]] && return 0
  echo ""
  echo "Stopping services this script started..."

  [[ -n "$FRONTEND_PID" ]] && stop_service frontend "$FRONTEND_PID" "$FRONTEND_PORT"
  [[ -n "$BACKEND_PID"  ]] && stop_service backend  "$BACKEND_PID"  "$BACKEND_PORT"

  if [[ -n "$STARTED_COMPOSE" ]]; then
    echo "  podman compose stop: ${COMPOSE_SERVICES[*]}"
    if ! compose ${PROFILE_ARGS[@]+"${PROFILE_ARGS[@]}"} stop "${COMPOSE_SERVICES[@]}" >/dev/null 2>&1; then
      cat <<EOF
  WARNING: 'podman compose stop' did not complete cleanly. Stop manually with:
      cd "$SCRIPT_DIR" && podman compose -f $COMPOSE_FILE_NAME ${PROFILE_ARGS[*]:-} stop ${COMPOSE_SERVICES[*]}
EOF
    fi
    echo "  (containers stopped, not removed — data volumes kept. 'podman compose down' to remove.)"
  fi

  # If anything is still listening on our ports, tell the user how to finish.
  warn_leftover() {
    local nm="$1" port="$2" started="$3" leftover
    [[ -z "$started" ]] && return 0
    leftover="$(pids_on_port "$port" | tr '\n' ' ')"
    [[ -n "${leftover// /}" ]] && \
      echo "  WARNING: $nm still has a listener on :$port (pid(s): ${leftover% }) — kill with: taskkill //F //T //PID <pid>"
  }
  warn_leftover backend  "$BACKEND_PORT"  "$BACKEND_PID"
  warn_leftover frontend "$FRONTEND_PORT" "$FRONTEND_PID"
  echo "Done."
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# --- demo mode: resolve + seed ----------------------------------------
resolve_demo_mode() {
  # Precedence: an explicit DEMO_MODE in the environment wins; otherwise demo
  # mode is always on (no interactive prompt) for D, L, and R.
  if [[ -n "${DEMO_MODE:-}" ]]; then
    case "${DEMO_MODE,,}" in
      1|true|yes|on) DEMO_MODE=true;  DEMO_MODE_ON="yes" ;;
      *)             DEMO_MODE=false; DEMO_MODE_ON="no"  ;;
    esac
    echo ""
    echo "Demo mode: ${DEMO_MODE_ON^^}  (from environment: DEMO_MODE=$DEMO_MODE)"
  else
    # Demo mode is always on for D, L, and R — no interactive prompt.
    DEMO_MODE=true; DEMO_MODE_ON="yes"
    echo "Demo mode: ${DEMO_MODE_ON^^}"
  fi
  export DEMO_MODE
}

seed_demo_evidence() {
  local url="$BACKEND_URL/api/v1/dev/seed-demo-evidence" body
  echo "Demo mode on — seeding demo evidence (POST $url)"
  if ! body="$(curl -s -f -m 20 -X POST -H 'Content-Type: application/json' "$url" 2>/dev/null)"; then
    DEMO_SEED_STATUS="failed"
    DEMO_SEED_DETAIL="backend unreachable or endpoint returned an error"
    echo "  WARNING: demo-evidence seed failed ($DEMO_SEED_DETAIL) — continuing anyway." >&2
    return 0
  fi
  local seeded created dups
  seeded="$(printf '%s' "$body"  | grep -oE '"seeded":[0-9]+'     | grep -oE '[0-9]+')"
  created="$(printf '%s' "$body" | grep -oE '"created":[0-9]+'    | grep -oE '[0-9]+')"
  dups="$(printf '%s' "$body"    | grep -oE '"duplicates":[0-9]+' | grep -oE '[0-9]+')"
  DEMO_SEED_STATUS="ok"
  DEMO_SEED_DETAIL="seeded=${seeded:-?} created=${created:-?} duplicates=${dups:-?}"
  echo "  demo-evidence seed OK — $DEMO_SEED_DETAIL"
}

# --- service starters ---------------------------------------------------
start_backend() {
  local profile="$1"   # "" for the default (container infra) profile, or "dev"
  local mvn="./mvnw"; [[ -x "$BACKEND_DIR/mvnw" ]] || mvn="./mvnw.cmd"
  local demo="${DEMO_MODE:-false}"
  # Always activate the "local" profile so a developer's gitignored
  # backend-java/config/application-local.yml (if present) is picked up. It is a
  # no-op when that file doesn't exist, so this changes nothing for a fresh clone.
  local profiles="local"; [[ -n "$profile" ]] && profiles="$profile,local"
  # Strict (Phase 1) controls: always bind the local containers (application-phase1-local.yml) and tell the
  # backend which of them are running, so the others report "Collection failed: container ... is not running".
  profiles="phase1-local,local"; [[ -n "$profile" ]] && profiles="$profile,phase1-local,local"
  # BACKEND_EXTRA_JVM_ARGS lets a caller (e.g. run_demo) inject extra JVM args
  # for its invocation only; unset/empty for every other caller, so this is a
  # no-op everywhere except where it's explicitly set beforehand.
  local jvm_args=""
  [[ "$demo" == "true" ]] && jvm_args="-DDEMO_MODE=true"
  [[ -n "${BACKEND_EXTRA_JVM_ARGS:-}" ]] && jvm_args="${jvm_args:+$jvm_args }${BACKEND_EXTRA_JVM_ARGS}"
  local running=""
  if [[ -z "$DRYRUN" ]]; then
    have podman && running="$(podman ps --format '{{.Names}}' 2>/dev/null | tr -d '\r' | grep '^pramaan-' | paste -sd, -)"
    jvm_args="${jvm_args:+$jvm_args }-Dpramaan.phase1.running-containers=${running:-none}"
  fi
  if [[ -n "$DRYRUN" ]]; then
    local prof_dry=" -Dspring-boot.run.profiles=$profiles"
    local demo_arg_dry=""; [[ -n "$jvm_args" ]] && demo_arg_dry=" -Dspring-boot.run.jvmArguments=$jvm_args"
    echo "[dry-run] (cd backend-java && $mvn -q spring-boot:run${prof_dry}${demo_arg_dry}) >> $BACKEND_LOG 2>&1 &"
    BACKEND_PID="dryrun"; return 0
  fi
  echo "Starting backend (${profile:-default profile}) -> $BACKEND_LOG"
  # DEMO_MODE was resolved by resolve_demo_mode and exported, so the plugin fork
  # inherits it. We ALSO pass it as a JVM system property so it survives the
  # mvnw.cmd -> cmd.exe hop on Windows; Spring resolves application.yml's
  # ${DEMO_MODE:false} from system properties too.
  echo "  demo-mode: $demo  -> pramaan.demo-mode"
  local run_args=(-q spring-boot:run -Dspring-boot.run.profiles="$profiles")
  [[ -n "$jvm_args" ]] && run_args+=(-Dspring-boot.run.jvmArguments="$jvm_args")
  : > "$BACKEND_LOG"
  (
    cd "$BACKEND_DIR"
    exec "$mvn" "${run_args[@]}"
  ) >>"$BACKEND_LOG" 2>&1 &
  BACKEND_PID=$!
  echo "  backend pid $BACKEND_PID"
  follow_file backend "$BACKEND_LOG"
}

start_frontend() {
  if [[ -n "$DRYRUN" ]]; then
    echo "[dry-run] (cd frontend-react && npm run dev) >> $FRONTEND_LOG 2>&1 &"
    FRONTEND_PID="dryrun"; return 0
  fi
  echo "Starting frontend -> $FRONTEND_LOG"
  : > "$FRONTEND_LOG"
  ( cd "$FRONTEND_DIR"
    if [[ ! -d node_modules ]]; then
      echo "node_modules missing — running npm install..."
      npm install || exit 1
    fi
    exec npm run dev
  ) >>"$FRONTEND_LOG" 2>&1 &
  FRONTEND_PID=$!
  echo "  frontend pid $FRONTEND_PID"
  follow_file frontend "$FRONTEND_LOG"
}

require_podman() {
  [[ -n "$DRYRUN" ]] && { echo "[dry-run] would verify Podman (starting the machine if needed)"; return 0; }
  local tool
  for tool in podman podman-compose; do
    if ! have "$tool"; then
      echo "" >&2
      echo "ERROR: '$tool' not found on PATH (see docs/DEVELOPER_SETUP.md) or choose R (Normal, no containers)." >&2
      exit 1
    fi
  done
  podman info >/dev/null 2>&1 && return 0
  if [[ -z "$(podman machine list --quiet 2>/dev/null)" ]]; then
    echo "No Podman machine yet — creating one (first run only)..."
    podman machine init || true
  fi
  echo "Podman isn't responding — starting the Podman machine..."
  podman machine start || true
  if ! podman info >/dev/null 2>&1; then
    echo "" >&2
    echo "ERROR: Podman is still not responding. Check 'podman machine list', or choose R." >&2
    exit 1
  fi
}

# The certificate-expiry control reads a PUBLIC test certificate; recreate it if missing or about to expire.
ensure_test_certificate() {
  local dir="$SCRIPT_DIR/infra/certs"
  openssl x509 -in "$dir/test-public.pem" -noout -checkend 604800 >/dev/null 2>&1 && return 0
  echo "Creating the public test certificate (infra/certs/test-public.pem)..."
  mkdir -p "$dir"
  ( cd "$dir" \
    && MSYS2_ARG_CONV_EXCL='*' openssl req -x509 -newkey rsa:2048 -nodes -keyout .discard.key \
         -out test-public.pem -days 365 -subj '/CN=pramaan-test.local' >/dev/null 2>&1
    status=$?; rm -f .discard.key; exit $status ) \
    || { echo "ERROR: could not create the test certificate (is 'openssl' available?)." >&2; exit 1; }
}

# Leave out the heaviest POC services when the Podman machine cannot hold them: starting them anyway gets
# containers killed for lack of memory.
fit_poc_to_memory() {
  [[ -n "$POC_ENABLED" ]] || return 0
  local mem svc keep=()
  mem="$(podman info --format '{{.Host.MemTotal}}' 2>/dev/null | tr -d '\r')"
  [[ "$mem" =~ ^[0-9]+$ ]] || return 0
  for svc in "${POC_SERVICES[@]}"; do
    if { [[ "$svc" == yugabytedb ]] && (( mem < 5 * 1024 ** 3 )); } \
      || { [[ "$svc" == oracle ]] && (( mem < 5 * 1024 ** 3 / 2 )); }; then
      POC_SKIPPED+=("$svc")
    else
      keep+=("$svc")
    fi
  done
  POC_SERVICES=("${keep[@]}")
  (( ${#POC_SKIPPED[@]} > 0 )) || return 0
  echo "  Podman has $((mem / 1024 / 1024)) MiB: not starting ${POC_SKIPPED[*]}; their controls report Collection failed."
}

# --- image pre-pull -------------------------------------------------------
# Pull one image at a time with retries, so a single registry hiccup can't abort
# everything (`compose up` pulls in parallel and aborts every pull when one
# fails). Core failures are fatal; POC failures degrade to SIMULATED.
PULL_RETRIES=3

# "<service> <image>" lines for every service, POC profile included. Pins live
# only in podman-compose.yml; this just reads them back.
service_images() {
  compose --profile poc config 2>/dev/null | tr -d '\r' | awk '
    /^[^ ]/ { sect = $1 }
    sect == "services:" && /^  [A-Za-z0-9_-]+:$/ { svc = $1; sub(":", "", svc) }
    sect == "services:" && /^    image:/ { print svc, $2 }'
}

image_of() {  # $1 service — reads $SVC_IMAGES
  awk -v s="$1" '$1 == s { print $2 }' <<< "$SVC_IMAGES"
}

load_service_images() {
  SVC_IMAGES="$(service_images)"
  if [[ -z "$SVC_IMAGES" ]]; then
    echo "ERROR: could not read images from podman-compose.yml ('podman compose config' failed)." >&2
    exit 1
  fi
}

# $1 image — 0 if present/pulled, 1 after PULL_RETRIES failed attempts.
pull_one() {
  local img="$1" attempt=1 delay=5
  if podman image exists "$img"; then
    echo "  $img — already present."
    return 0
  fi
  while :; do
    echo "  Pulling $img (attempt $attempt/$PULL_RETRIES)..."
    podman pull "$img" && return 0
    (( attempt >= PULL_RETRIES )) && return 1
    echo "  pull failed — retrying in ${delay}s..." >&2
    sleep "$delay"; attempt=$((attempt + 1)); delay=$((delay * 3))
  done
}

# $@ failed images
print_pull_failures() {
  local img
  echo ""
  echo "ERROR: could not pull $# image(s) after $PULL_RETRIES attempts:"
  printf '    %s\n' "$@"
  echo "  Likely causes: no network / corporate proxy, registry rate limit or auth"
  echo "  (401/UNAUTHORIZED: try 'podman logout <registry>' then 'podman login <registry>')."
  echo "  Retry just the pull with:"
  for img in "$@"; do echo "      podman pull $img"; done
}

# Core images (STORAGE_SERVICES): any failure is fatal — never start a half stack.
pull_core_images() {
  local svc img failed=()
  for svc in "${STORAGE_SERVICES[@]}"; do
    img="$(image_of "$svc")"
    [[ -z "$img" ]] && { echo "ERROR: no image found for service '$svc' in podman-compose.yml." >&2; exit 1; }
    pull_one "$img" || failed+=("$img")
  done
  if (( ${#failed[@]} > 0 )); then
    { print_pull_failures "${failed[@]}"; echo "  then re-run ./start.sh."; } >&2
    exit 1
  fi
}

# POC images: never fatal. Fills POC_UP_SERVICES (pulled OK) and POC_MISSING
# (failed). Anything missing means the backend stays SIMULATED.
POC_UP_SERVICES=()
POC_MISSING=()
pull_poc_images() {
  local svc img failed=()
  echo "POC services are included."
  echo "  NOTE: the oracle-free and yugabyte images are large — a first run can take"
  echo "  several minutes to download."
  for svc in "${POC_SERVICES[@]}"; do
    img="$(image_of "$svc")"
    if [[ -n "$img" ]] && pull_one "$img"; then
      POC_UP_SERVICES+=("$svc")
    else
      POC_MISSING+=("$svc"); failed+=("${img:-$svc}")
    fi
  done
  if (( ${#failed[@]} > 0 )); then
    {
      print_pull_failures "${failed[@]}"
      if (( ${#POC_UP_SERVICES[@]} > 0 )); then
        echo "  Starting only the POC services that pulled: ${POC_UP_SERVICES[*]}"
      fi
      echo "  Continuing without the missing POC services — predefined queries will run SIMULATED."
    } >&2
  fi
}

start_app_layer() {
  # $1: backend profile ("" or "dev")
  local profile="$1"
  start_backend "$profile"
  [[ -n "$DRYRUN" ]] || wait_for_http "$BACKEND_URL/actuator/health" "backend" 180 || exit 1
  if [[ "${DEMO_MODE:-false}" == "true" ]]; then
    if [[ -n "$DRYRUN" ]]; then
      echo "[dry-run] would POST $BACKEND_URL/api/v1/dev/seed-demo-evidence"
    else
      seed_demo_evidence
    fi
  fi
  start_frontend
  [[ -n "$DRYRUN" ]] || wait_for_http "$FRONTEND_URL" "frontend" 120 || exit 1
  if [[ -n "$DRYRUN" ]]; then echo "[dry-run] would poll $BACKEND_URL and $FRONTEND_URL, then wait for Ctrl+C"; return 0; fi

  local demo_line="    Demo    : off"
  if [[ "$DEMO_MODE_ON" == "yes" ]]; then
    case "$DEMO_SEED_STATUS" in
      ok)     demo_line="    Demo    : ON — evidence seeded ($DEMO_SEED_DETAIL)" ;;
      failed) demo_line="    Demo    : ON — seed FAILED ($DEMO_SEED_DETAIL); retry: curl -X POST $BACKEND_URL/api/v1/dev/seed-demo-evidence" ;;
      *)      demo_line="    Demo    : ON" ;;
    esac
  fi

  cat <<EOF

────────────────────────────────────────────────────────
  Pramaan Next is up.
    Backend : $BACKEND_URL        (log: $BACKEND_LOG)
    Frontend: $FRONTEND_URL        (log: $FRONTEND_LOG)
$( [[ -n "$STARTED_COMPOSE" ]] && echo "    Podman  : ${CONTAINER_LINE:-${COMPOSE_SERVICES[*]}}" )
    Queries : $PREDEFINED_MODE (predefined-queries.mode)
$demo_line

  Press Ctrl+C to stop everything this script started.
────────────────────────────────────────────────────────
EOF

  # Keep running until interrupted; then the EXIT trap cleans up.
  #
  # Liveness is judged by the *ports/health endpoints*, not by the captured
  # $! — see the note on MONITOR_* above. A service is only considered down
  # after MONITOR_GRACE_FAILS consecutive failed polls, so one slow response
  # (GC pause, HMR rebuild) can't trigger a false shutdown.
  local back_fails=0 front_fails=0 down=""
  while :; do
    sleep "$MONITOR_INTERVAL"
    [[ -n "$CLEANED" ]] && return 0   # trap fired during our sleep — stop quietly

    if http_ok "$BACKEND_URL/actuator/health"; then back_fails=0
    else
      back_fails=$((back_fails + 1))
      echo "  backend health check failed ($back_fails/$MONITOR_GRACE_FAILS) on :$BACKEND_PORT"
    fi

    if http_ok "$FRONTEND_URL"; then front_fails=0
    else
      front_fails=$((front_fails + 1))
      echo "  frontend check failed ($front_fails/$MONITOR_GRACE_FAILS) on :$FRONTEND_PORT"
    fi

    if (( back_fails >= MONITOR_GRACE_FAILS )); then down="backend (:$BACKEND_PORT)"; break; fi
    if (( front_fails >= MONITOR_GRACE_FAILS )); then down="frontend (:$FRONTEND_PORT)"; break; fi
  done
  echo "$down stopped responding — shutting down."
}

run_demo() {
  require_podman
  if [[ -z "$DRYRUN" ]]; then
    ensure_test_certificate
    fit_poc_to_memory
  fi
  local svc ports="$BACKEND_PORT $FRONTEND_PORT"
  for svc in "${STORAGE_SERVICES[@]}"; do ports+=" $(ports_of "$svc")"; done
  if [[ -n "$POC_ENABLED" ]]; then
    for svc in "${POC_SERVICES[@]}"; do ports+=" $(ports_of "$svc")"; done
  fi
  require_ports_free $ports
  if [[ -n "$POC_ENABLED" ]]; then
    echo "Demo mode: starting the full container stack (core + POC services)..."
  else
    echo "Demo mode: WITHOUT_POC=1 — starting core only (postgres, pgvector, minio)..."
  fi
  # Windows JVMs map the OS zone "India Standard Time" to the legacy
  # tz-database alias "Asia/Calcutta", which Postgres 16 rejects in the
  # startup packet's "TimeZone" parameter (pgjdbc sends this directly,
  # independent of any JDBC URL "options" override). Force a valid zone for
  # this container-Postgres path only — see CLAUDE.md decision log.
  #
  # Option D is the only mode where minio/pgvector actually have somewhere to
  # point at (localhost:9000 / localhost:5434, both started above), so this is
  # also the only place object-store/vector-store default away from
  # filesystem/memory. L and R keep the filesystem/memory defaults from
  # application.yml unless a developer overrides them explicitly.
  #
  # Same reasoning for predefined-queries.mode=LIVE: it is set only when every
  # POC container (aerospike/nginx/aurora-mysql/yugabyte/oracle/rhel — the full
  # set every TechnologyLiveExecutor needs) was pulled, started and is healthy.
  # Otherwise LIVE would make the ECS-status badge claim "Ready" for controls
  # whose containers aren't there — stays SIMULATED (the application.yml
  # default), as in L and R.
  BACKEND_EXTRA_JVM_ARGS="-Duser.timezone=Asia/Kolkata -Dpramaan.object-store.driver=minio -Dpramaan.ai.vector-store=pgvector"
  if [[ -n "$DRYRUN" ]]; then
    echo "[dry-run] pre-pull core images (fatal on failure)${POC_ENABLED:+, then POC images (non-fatal)} — 3 attempts each"
    echo "[dry-run] podman compose ${POC_ENABLED:+--profile poc }up -d <services>"
    echo "[dry-run] wait for pramaan-postgres health${POC_ENABLED:+, then each POC container (warn only); LIVE only if all healthy}"
    start_app_layer ""; return 0
  fi
  echo "Pre-pulling images..."
  load_service_images
  pull_core_images
  [[ -n "$POC_ENABLED" ]] && pull_poc_images

  COMPOSE_SERVICES=( "${STORAGE_SERVICES[@]}" )
  if (( ${#POC_UP_SERVICES[@]} > 0 )); then
    PROFILE_ARGS=(--profile poc)
    COMPOSE_SERVICES+=( "${POC_UP_SERVICES[@]}" )
  fi
  STARTED_COMPOSE=1
  compose ${PROFILE_ARGS[@]+"${PROFILE_ARGS[@]}"} up -d "${COMPOSE_SERVICES[@]}" \
    || { echo "podman compose up failed." >&2; exit 1; }
  follow_containers
  wait_for_container_healthy "pramaan-postgres" "PostgreSQL" 120 || exit 1

  # POC services: wait on each one's healthcheck, warn (never abort) on timeout.
  local unhealthy=()
  for svc in "${POC_UP_SERVICES[@]+"${POC_UP_SERVICES[@]}"}"; do
    wait_for_container_healthy "pramaan-$svc" "$svc" "$POC_WAIT_TIMEOUT" \
      || { echo "  WARNING: $svc not healthy — continuing; predefined queries will run SIMULATED." >&2; unhealthy+=("$svc"); }
  done

  if [[ -n "$POC_ENABLED" && ${#POC_SKIPPED[@]} -eq 0 && ${#POC_MISSING[@]} -eq 0 && ${#unhealthy[@]} -eq 0 ]]; then
    PREDEFINED_MODE="LIVE"
    BACKEND_EXTRA_JVM_ARGS="$BACKEND_EXTRA_JVM_ARGS -Dpramaan.predefined-queries.mode=LIVE"
  fi

  CONTAINER_LINE=""
  for svc in "${COMPOSE_SERVICES[@]}"; do
    CONTAINER_LINE+="$svc"
    [[ " ${unhealthy[*]-} " == *" $svc "* ]] && CONTAINER_LINE+="(not healthy)"
    CONTAINER_LINE+=" "
  done
  [[ ${#POC_SKIPPED[@]} -gt 0 ]] && CONTAINER_LINE+="| skipped (low memory): ${POC_SKIPPED[*]} "
  [[ ${#POC_MISSING[@]} -gt 0 ]] && CONTAINER_LINE+="| not started (pull failed): ${POC_MISSING[*]}"
  start_app_layer ""      # default profile -> container Postgres/pgvector/MinIO
}

run_lowmem() {
  require_podman
  local svc ports="$BACKEND_PORT $FRONTEND_PORT"
  for svc in "${STORAGE_SERVICES[@]}"; do ports+=" $(ports_of "$svc")"; done
  require_ports_free $ports
  echo "Low-mem mode: starting storage containers only: ${STORAGE_SERVICES[*]}"
  if [[ -n "$DRYRUN" ]]; then
    echo "[dry-run] pre-pull core images (3 attempts each), then podman compose up -d ${STORAGE_SERVICES[*]}"
    echo "[dry-run] wait for pramaan-postgres container to accept connections (pg_isready)"
    start_app_layer ""; return 0
  fi
  echo "Pre-pulling images..."
  load_service_images
  pull_core_images
  COMPOSE_SERVICES=( "${STORAGE_SERVICES[@]}" )
  STARTED_COMPOSE=1
  compose up -d "${STORAGE_SERVICES[@]}" || { echo "podman compose up failed." >&2; exit 1; }
  follow_containers
  wait_for_postgres_ready "pramaan-postgres" "PostgreSQL" 120 || exit 1
  # same Windows timezone workaround as option D (see CLAUDE.md decision log)
  BACKEND_EXTRA_JVM_ARGS="-Duser.timezone=Asia/Kolkata"
  start_app_layer ""      # default profile -> container Postgres/pgvector/MinIO
}

run_normal() {
  echo "Normal mode: no containers. Backend on the 'dev' profile (H2 + filesystem)."
  require_ports_free "$BACKEND_PORT" "$FRONTEND_PORT"
  start_app_layer "dev"
}

# --- menu --------------------------------------------------------------
cat <<'EOF'

Pramaan Next — choose startup mode
  D) Demo    — full Podman stack (core + the POC services that fit in
               the machine's memory) + backend (dev profile pointing at container
               infra) + frontend
  L) Low mem — only storage containers from podman-compose.yml (Postgres,
               pgvector, MinIO, Redis if present) + backend + frontend,
               no other containers
  R) Normal  — no containers. backend on the H2 dev profile + frontend only
  Q) Quit
EOF

read -rp $'\nChoice: ' choice
case "${choice^^}" in
  D|L|R) resolve_demo_mode ;;
esac
case "${choice^^}" in
  D) run_demo ;;
  L) run_lowmem ;;
  R) run_normal ;;
  Q|"") echo "Bye."; trap - EXIT; exit 0 ;;
  *) echo "Unknown choice: $choice" >&2; trap - EXIT; exit 1 ;;
esac
