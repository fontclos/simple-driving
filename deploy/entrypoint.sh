#!/usr/bin/env bash
set -euo pipefail

GH_JAR="/app/routing/data/graphhopper-web-11.1.jar"
PORT="${PORT:-8080}"

echo "[entrypoint] Starting GraphHopper 11.1 from pre-built Piemonte graph-cache..."
java -Xmx2200m -Xms512m -jar "$GH_JAR" server /app/routing/config.yml &
GH_PID=$!

cleanup() {
  kill "$GH_PID" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

for i in $(seq 1 60); do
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

echo "[entrypoint] Starting FastAPI & MapLibre Demo on port ${PORT}..."
cd /app/backend
exec /app/backend/.venv/bin/uvicorn main:app --host 0.0.0.0 --port "$PORT"
