#!/usr/bin/env bash
# Mobius Lab end-to-end demo: promoter vs non-promoter classification (Genomic Benchmarks).
# Usage: BASE=http://localhost:58080 MAX_MINUTES=30 ./demo/run-demo.sh
set -u
BASE="${BASE:-http://localhost:58080}"
MAX_MINUTES="${MAX_MINUTES:-30}"
DIR="$(cd "$(dirname "$0")" && pwd)"
TASKS="$DIR/promoters/tasks.jsonl"
command -v cygpath >/dev/null 2>&1 && TASKS="$(cygpath -m "$TASKS")"  # Git Bash + Windows curl
GOAL="Classify 251-bp human DNA sequences as promoter vs non-promoter; score = exact label accuracy"

HAVE_JQ=0; command -v jq >/dev/null 2>&1 && HAVE_JQ=1

# Extracts a top-level/dotted field from JSON on stdin (jq if available, else a regex fallback for flat strings).
field() {
  if [ "$HAVE_JQ" = 1 ]; then jq -r "$1 // empty"; else
    local key="${1##*.}"; grep -o "\"$key\":[^,}]*" | head -n1 | sed -E 's/^"[^"]*":"?([^"]*)"?$/\1/'; fi
}

die() { echo "FAILED at step: $1" >&2; [ -n "${2:-}" ] && echo "$2" >&2; exit 1; }

# call STEP METHOD PATH [curl args...] -> sets RESP to the body; exits the script on non-2xx with the server message.
call() {
  local step="$1" method="$2" path="$3"; shift 3
  local out code body
  out=$(curl -s -w $'\n%{http_code}' -X "$method" "$BASE$path" "$@") || die "$step" "cannot reach $BASE"
  code="${out##*$'\n'}"; body="${out%$'\n'*}"
  if [ "${code:0:1}" != "2" ]; then
    die "$step" "HTTP $code: $body
Hint: steps from 'post goal' onwards call models; install Claude Code so `claude` is on PATH and restart the server."
  fi
  RESP="$body"
}

echo "== 1. health"
call health GET /api/health; H="$RESP"; echo "$H"
echo "$H" | grep -q '"claudeCli":false' && echo "WARNING: local Claude CLI not found; model steps will fail." >&2

echo "== 2. create project"
call "create project" POST /api/projects -H 'Content-Type: application/json' \
  -d "{\"name\":\"promoter-demo-$(date +%s)\",\"rootFolder\":null}"; P="$RESP"
PID=$(echo "$P" | field .id); [ -n "$PID" ] || die "create project" "$P"
BOARD=$(echo "$P" | field .boardId)
echo "project=$PID board=$BOARD"

echo "== 3. upload tasks.jsonl"
call upload POST "/api/projects/$PID/uploads" -F "file=@$TASKS;type=application/x-ndjson"; U="$RESP"; echo "$U"

echo "== 4. post research goal"
call "post goal" POST "/api/projects/$PID/messages" -H 'Content-Type: application/json' \
  -d "{\"text\":\"$GOAL\"}" ; echo "ok"

echo "== 5. draft design"
call "draft design" POST "/api/projects/$PID/design/draft"; D="$RESP"
VER=$(echo "$D" | field .version); echo "design version=$VER"

echo "== 6. approve design v$VER"
call approve POST "/api/projects/$PID/design/$VER/approve"; echo "ok"

echo "== 7. deploy (hold 2000 ms)"
call deploy POST "/api/projects/$PID/deploy" -H 'Content-Type: application/json' -d '{"holdMillis":2000}'; R="$RESP"
echo "$R"
echo "$R" | grep -q '"deployed":true' || die deploy "$R"
if [ "$HAVE_JQ" = 1 ]; then
  AGENT=$(echo "$R" | jq -r '[.agentIds[] | select(startswith("master") | not)][0] // .agentIds[0]')
  BOARD=$(echo "$R" | jq -r '.project.boardId // empty'); [ -n "$BOARD" ] || BOARD=$(echo "$P" | field .boardId)
else
  AGENT=$(echo "$R" | grep -o '"agentIds":\["[^"]*"' | sed -E 's/.*"([^"]*)"$/\1/')
fi
echo "agent=$AGENT board=$BOARD goal=$PID"

echo "== 8. watching evolution (every 10 s, max $MAX_MINUTES min)"
END=$(( $(date +%s) + MAX_MINUTES * 60 ))
while [ "$(date +%s)" -lt "$END" ]; do
  T=$(curl -s "$BASE/api/evolution/$PID/tree"); B=$(curl -s "$BASE/api/tasks/$BOARD")
  if [ "$HAVE_JQ" = 1 ]; then
    echo "[$(date +%T)] tree nodes=$(echo "$T" | jq 'if type=="array" then length else (.nodes // [] | length) end' 2>/dev/null)" \
         "tasks=$(echo "$B" | jq -c '[.[]?.status] | group_by(.) | map({(.[0]): length}) | add' 2>/dev/null)"
  else
    echo "[$(date +%T)] tree=$(echo "$T" | cut -c1-120) tasks=$(echo "$B" | cut -c1-120)"
  fi
  sleep 10
done

echo "== 9. final held-out comparison"
call final POST "/api/evolution/$PID/final?agentId=$AGENT"; F="$RESP"; echo "$F"
echo "baseline held-out accuracy: $(echo "$F" | field .baselineHeldOut)"
echo "current  held-out accuracy: $(echo "$F" | field .currentHeldOut)"
