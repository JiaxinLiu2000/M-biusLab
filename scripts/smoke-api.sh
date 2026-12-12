#!/usr/bin/env bash
# Smoke test for the Mobius Lab REST API. Usage: BASE=http://localhost:58080 scripts/smoke-api.sh
set -u
BASE="${BASE:-http://localhost:58080}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$ROOT/runtime/smoke"
mkdir -p "$TMP"
PASS=0; FAIL=0; FAILED=()

# check NAME METHOD PATH [curl args...] — 2xx = PASS; body saved to $TMP/last.json
check() {
  local name="$1" method="$2" path="$3"; shift 3
  local code
  code=$(curl -s -o "$TMP/last.json" -w '%{http_code}' -X "$method" "$@" "$BASE$path")
  if [[ "$code" =~ ^2 ]]; then
    echo "PASS $name ($code)"; PASS=$((PASS+1))
  else
    echo "FAIL $name ($code) $(head -c 300 "$TMP/last.json")"; FAIL=$((FAIL+1)); FAILED+=("$name")
  fi
}
# json_field KEY — first string value of KEY in $TMP/last.json
json_field() { grep -o "\"$1\"[[:space:]]*:[[:space:]]*\"[^\"]*\"" "$TMP/last.json" | head -1 | sed 's/.*:[[:space:]]*"\(.*\)"/\1/'; }
JSON=(-H 'Content-Type: application/json')

check health GET /api/health
check projects.create POST /api/projects "${JSON[@]}" -d "{\"name\":\"smoke-$(date +%s)\"}"
PID=$(json_field id)
[ -z "$PID" ] && { echo "FAIL projects.create.id (no id in response)"; FAIL=$((FAIL+1)); FAILED+=(projects.create.id); PID=missing; }
check projects.list GET /api/projects
check projects.get GET "/api/projects/$PID"
check projects.messages.post POST "/api/projects/$PID/messages" "${JSON[@]}" -d '{"text":"smoke hello"}'
check projects.messages.list GET "/api/projects/$PID/messages"
check projects.upload POST "/api/projects/$PID/uploads" -F "file=@$ROOT/demo/promoters/tasks.jsonl"
check tasks.board GET "/api/tasks/$PID"
check tasks.events GET "/api/tasks/$PID/events"
check decisions.open GET /api/decisions/open
check safety.policy GET /api/safety/policy
check safety.settings GET /api/safety/settings
check safety.verdicts GET /api/safety/verdicts
check monitor.recent GET /api/monitor/recent
check monitor.stats GET /api/monitor/stats

# SSE: subscribe 5 s, trigger an action, expect at least one data:/event: line
SSE="$TMP/sse.txt"; : > "$SSE"
curl -s -N --max-time 5 -H 'Accept: text/event-stream' "$BASE/api/monitor/stream" > "$SSE" 2>/dev/null &
SSE_PID=$!
sleep 1
curl -s -o /dev/null "${JSON[@]}" -X POST -d '{"text":"smoke sse trigger"}' "$BASE/api/projects/$PID/messages"
curl -s -o /dev/null "${JSON[@]}" -X POST -d '{"title":"smoke sse task"}' "$BASE/api/tasks/$PID/items"
wait "$SSE_PID" 2>/dev/null
n=$(grep -cE '^(data|event):' "$SSE")
if [ "$n" -gt 0 ]; then echo "PASS monitor.stream ($n lines)"; PASS=$((PASS+1))
else echo "FAIL monitor.stream (0 lines) $(head -c 300 "$SSE")"; FAIL=$((FAIL+1)); FAILED+=(monitor.stream); fi

check usage GET /api/usage
check memory.graph GET /api/memory/graph
check workspace.files GET /api/workspace/files
check evolution.tree GET "/api/evolution/$PID/tree"

echo "----"
echo "SUMMARY: $PASS passed, $FAIL failed${FAILED:+ (${FAILED[*]})}"
[ "$FAIL" -eq 0 ]
