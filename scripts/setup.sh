#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

GH_VERSION="11.1"
GH_JAR="routing/data/graphhopper-web-${GH_VERSION}.jar"
OSM_PBF="routing/data/nord-ovest-latest.osm.pbf"

mkdir -p routing/data routing/custom_models

if [ ! -f "$GH_JAR" ]; then
  echo "Downloading GraphHopper ${GH_VERSION}..."
  curl -fL --progress-bar -o "$GH_JAR" \
    "https://github.com/graphhopper/graphhopper/releases/download/${GH_VERSION}/graphhopper-web-${GH_VERSION}.jar"
else
  echo "GraphHopper JAR already exists: $GH_JAR"
fi

if [ ! -f "$OSM_PBF" ]; then
  echo "Downloading Geofabrik Nord-Ovest (Piemonte/Lombardia/Liguria/VdA) OSM extract for local dev..."
  echo "(Note: Cloud Run Docker builds merge both nord-ovest + nord-est for full Northern Italy.)"
  curl -fL --progress-bar -o "$OSM_PBF" \
    "https://download.geofabrik.de/europe/italy/nord-ovest-latest.osm.pbf"
else
  echo "OSM PBF already exists: $OSM_PBF"
fi

if [ ! -d "backend/.venv" ]; then
  echo "Creating Python virtualenv..."
  python3 -m venv backend/.venv
fi

echo "Installing Python dependencies..."
backend/.venv/bin/pip install --quiet --upgrade pip
backend/.venv/bin/pip install --quiet -r backend/requirements.txt

echo "Setup complete! Start the local stack with: ./scripts/start.sh"
