#!/usr/bin/env bash
# Registers this machine as a Mobius Lab node and sends a heartbeat every 10 s (Ctrl+C to stop).
# Usage: MOBIUS_URL=http://192.168.1.20:58080 NODE_KIND=GPU_SERVER NODE_DEVICES='["Illumina MiSeq"]' scripts/lab-node-agent.sh
set -euo pipefail

MOBIUS_URL="${MOBIUS_URL:-http://localhost:58080}"
NODE_HOSTNAME="${NODE_HOSTNAME:-$(hostname)}"
NODE_KIND="${NODE_KIND:-WORKSTATION}"
NODE_ADDRESS="${NODE_ADDRESS:-}"
NODE_DEVICES="${NODE_DEVICES:-[]}"
NODE_GPUS="${NODE_GPUS:-[]}"
INTERVAL="${HEARTBEAT_SECONDS:-10}"

# Counts logical CPUs on Linux, macOS and Git Bash for Windows.
cpu_count() {
  nproc 2>/dev/null || sysctl -n hw.ncpu 2>/dev/null || echo "${NUMBER_OF_PROCESSORS:-0}"
}

# Total RAM in GB (one decimal) where it can be detected, else 0.
ram_gb() {
  if [ -r /proc/meminfo ]; then
    awk '/MemTotal/ {printf "%.1f", $2/1024/1024}' /proc/meminfo
  elif command -v sysctl >/dev/null 2>&1 && sysctl -n hw.memsize >/dev/null 2>&1; then
    awk -v b="$(sysctl -n hw.memsize)" 'BEGIN {printf "%.1f", b/1024/1024/1024}'
  else
    echo 0
  fi
}

# Extracts the "id" field from the register response without requiring jq.
json_id() {
  sed -n 's/.*"id"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' | head -n 1
}

# Registers (idempotent by hostname) and prints the node id.
register() {
  local body
  body=$(printf '{"hostname":"%s","kind":"%s","address":%s,"capabilities":{"cpu":%s,"ramGb":%s,"gpus":%s,"os":"%s"},"hostedDevices":%s}' \
    "$NODE_HOSTNAME" "$NODE_KIND" "$( [ -n "$NODE_ADDRESS" ] && printf '"%s"' "$NODE_ADDRESS" || printf null )" \
    "$(cpu_count)" "$(ram_gb)" "$NODE_GPUS" "$(uname -s) $(uname -r)" "$NODE_DEVICES")
  curl -fsS --max-time 10 -H 'Content-Type: application/json' -d "$body" "$MOBIUS_URL/api/cluster/nodes/register" | json_id
}

NODE_ID=$(register)
if [ -z "$NODE_ID" ]; then
  echo "registration failed against $MOBIUS_URL" >&2
  exit 1
fi
echo "registered $NODE_HOSTNAME ($NODE_KIND) as $NODE_ID at $MOBIUS_URL; heartbeat every ${INTERVAL}s"

while true; do
  sleep "$INTERVAL"
  if ! curl -fsS --max-time 10 -X POST -o /dev/null "$MOBIUS_URL/api/cluster/nodes/$NODE_ID/heartbeat"; then
    echo "heartbeat failed; re-registering" >&2
    NODE_ID=$(register || true)
  fi
done
