# Self-contained Simple Driving (Northern Italy: Nord-Ovest + Nord-Est) container for GCP Cloud Run
# Layer order is optimized for fast incremental deploys:
#   1. Heavy OSM download + GraphHopper 11.1 import (cached unless routing/config.yml changes)
#   2. Python virtualenv & requirements.txt (cached unless requirements.txt changes)
#   3. ZTL catalog, FastAPI backend & Web Portal (rebuilds in seconds)
FROM eclipse-temurin:21-jre-noble

ARG GH_VERSION=11.1
ARG OSM_NW_URL=https://download.geofabrik.de/europe/italy/nord-ovest-latest.osm.pbf
ARG OSM_NE_URL=https://download.geofabrik.de/europe/italy/nord-est-latest.osm.pbf

RUN apt-get update \
    && apt-get install -y --no-install-recommends python3 python3-venv python3-pip curl ca-certificates osmium-tool \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

# 1. Pre-build Northern Italy GraphHopper cache & extract OSM autovelox catalog
#    (uses stdlib python3 only, so requirements.txt edits never invalidate this 5-min layer!)
COPY routing/config.yml /app/routing/config.yml
COPY routing/extract_osm_extras.py /app/routing/extract_osm_extras.py
RUN mkdir -p /app/routing/data /app/routing/custom_models \
    && curl -fL -o "/app/routing/data/graphhopper-web-${GH_VERSION}.jar" \
      "https://github.com/graphhopper/graphhopper/releases/download/${GH_VERSION}/graphhopper-web-${GH_VERSION}.jar" \
    && curl -fL -o /app/routing/data/nord-ovest-latest.osm.pbf "${OSM_NW_URL}" \
    && curl -fL -o /app/routing/data/nord-est-latest.osm.pbf "${OSM_NE_URL}" \
    && osmium merge --overwrite \
      /app/routing/data/nord-ovest-latest.osm.pbf \
      /app/routing/data/nord-est-latest.osm.pbf \
      -o /app/routing/data/northern-italy-latest.osm.pbf \
    && rm -f /app/routing/data/nord-ovest-latest.osm.pbf /app/routing/data/nord-est-latest.osm.pbf \
    && osmium tags-filter /app/routing/data/northern-italy-latest.osm.pbf \
      n/highway=speed_camera n/enforcement=maxspeed \
      -o /app/routing/data/cameras.osm.pbf \
    && osmium export /app/routing/data/cameras.osm.pbf -f geojsonseq -o /app/routing/data/cameras.geojsonseq \
    && python3 /app/routing/extract_osm_extras.py /app/routing/data/cameras.geojsonseq /app/routing/data/speed_cameras.json \
    && rm -f /app/routing/data/cameras.osm.pbf /app/routing/data/cameras.geojsonseq \
    && java -Xmx5500m -Xms1g -jar "/app/routing/data/graphhopper-web-${GH_VERSION}.jar" import /app/routing/config.yml \
    && rm -f /app/routing/data/northern-italy-latest.osm.pbf

# 2. Install Python backend dependencies (cached unless requirements.txt changes)
COPY backend/requirements.txt /app/backend/requirements.txt
RUN python3 -m venv /app/backend/.venv \
    && /app/backend/.venv/bin/pip install --no-cache-dir --upgrade pip \
    && /app/backend/.venv/bin/pip install --no-cache-dir -r /app/backend/requirements.txt

# 3. Copy ZTL catalog, backend solver, bilingual Web Portal, and entrypoint
COPY routing/ztl_zones.json /app/routing/ztl_zones.json
COPY backend/ /app/backend/
COPY web/ /app/web/
COPY deploy/entrypoint.sh /app/deploy/entrypoint.sh
RUN chmod +x /app/deploy/entrypoint.sh

ENV PORT=8080
ENV GRAPHHOPPER_URL=http://127.0.0.1:8989
EXPOSE 8080

ENTRYPOINT ["/app/deploy/entrypoint.sh"]
