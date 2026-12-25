#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

GH_JAR="routing/data/graphhopper-web-11.1.jar"
if [ ! -f "$GH_JAR" ] || [ ! -f "routing/data/nord-ovest-latest.osm.pbf" ]; then
  echo "Missing GraphHopper JAR or OSM PBF. Run ./scripts/setup.sh first."
  exit 1
fi

cleanup() {
  echo ""
  echo "Shutting down Simple Driving..."
  kill "${GH_PID:-}" "${API_PID:-}" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

echo "Starting GraphHopper 11.1 on http://127.0.0.1:8989 (first run imports Nord-Ovest OSM graph, ~2-4 min)..."
java -Xmx4g -Xms1g -jar "$GH_JAR" server routing/config.yml > routing/graphhopper.log 2>&1 &
GH_PID=$!

echo -n "Waiting for GraphHopper to be ready"
for _ in $(seq 1 300); do
  if curl -sf http://127.0.0.1:8989/info >/dev/null 2>&1; then
    echo " ready!"
    break
  fi
  if ! kill -0 "$GH_PID" 2>/dev/null; then
    echo ""
    echo "GraphHopper exited unexpectedly. Last log lines:"
    tail -n 40 routing/graphhopper.log
    exit 1
  fi
  echo -n "."
  sleep 2
done

echo "Starting Simple Driving Portal & API on http://127.0.0.1:8000 ..."
cd backend
.venv/bin/uvicorn main:app --host 0.0.0.0 --port 8000 &
API_PID=$!

echo ""
echo "Simple Driving is running:"
echo "  Portal: http://localhost:8000"
echo "  Admin:  http://localhost:8000/admin"
echo "  Health: http://localhost:8000/api/health"
echo "Press Ctrl+C to stop both services."
wait "$API_PID"
