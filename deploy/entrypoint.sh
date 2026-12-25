#!/usr/bin/env bash
set -euo pipefail

GH_JAR="/app/routing/data/graphhopper-web-11.1.jar"
PORT="${PORT:-8080}"
GH_XMX="${GH_XMX:-5200m}"

echo "[entrypoint] Starting GraphHopper 11.1 from pre-built Northern Italy graph-cache (-Xmx${GH_XMX})..."
java -Xmx"${GH_XMX}" -Xms1024m -jar "$GH_JAR" server /app/routing/config.yml &
GH_PID=$!

cleanup() {
  kill "$GH_PID" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

for i in $(seq 1 90); do
  if curl -sf http://127.0.0.1:8989/info >/dev/null 2>&1; then
    echo "[entrypoint] GraphHopper ready after ${i}s"
    break
  fi
  if ! kill -0 "$GH_PID" 2>/dev/null; then
    echo "[entrypoint] GraphHopper exited unexpectedly" >&2
    exit 1
  fi
  sleep 1
done

echo "[entrypoint] Starting Simple Driving FastAPI server on port ${PORT}..."
cd /app/backend
exec /app/backend/.venv/bin/uvicorn main:app --host 0.0.0.0 --port "$PORT"
