#!/usr/bin/env bash
# Start the REST server after: conda activate reloc && source scripts/env.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
source "$ROOT/scripts/env.sh"

HOST="${VLOC_HOST:-0.0.0.0}"
PORT="${VLOC_PORT:-6666}"
LAN_IP="$(hostname -I 2>/dev/null | awk '{print $1}' || true)"

echo "VLOC server: http://${HOST}:${PORT}"
if [ -n "${LAN_IP}" ]; then
  echo "Phone (same Wi-Fi): http://${LAN_IP}:${PORT}"
fi
echo "Make sure TCP ${PORT} is allowed through the firewall."
exec python -m vloc.server.app --host "$HOST" --port "$PORT"
