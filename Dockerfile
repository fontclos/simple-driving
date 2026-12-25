# Self-contained Simple Driving (Piemonte / Nord-Ovest) container for GCP Cloud Run
# Pre-imports the GraphHopper 11.1 graph before copying app code so UI/API edits stay fast.
FROM eclipse-temurin:21-jre-noble

ARG GH_VERSION=11.1
ARG OSM_URL=https://download.geofabrik.de/europe/italy/nord-ovest-latest.osm.pbf

RUN apt-get update \
    && apt-get install -y --no-install-recommends python3 python3-venv python3-pip curl ca-certificates \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

# 1. Install Python backend dependencies (cached unless requirements.txt changes)
COPY backend/requirements.txt /app/backend/requirements.txt
RUN python3 -m venv /app/backend/.venv \
    && /app/backend/.venv/bin/pip install --no-cache-dir --upgrade pip \
    && /app/backend/.venv/bin/pip install --no-cache-dir -r /app/backend/requirements.txt

# 2. Pre-build the Piemonte/Nord-Ovest GraphHopper cache (cached unless routing/config.yml changes)
COPY routing/config.yml /app/routing/config.yml
RUN mkdir -p /app/routing/data /app/routing/custom_models \
    && curl -fL -o "/app/routing/data/graphhopper-web-${GH_VERSION}.jar" \
      "https://github.com/graphhopper/graphhopper/releases/download/${GH_VERSION}/graphhopper-web-${GH_VERSION}.jar" \
    && curl -fL -o /app/routing/data/nord-ovest-latest.osm.pbf "${OSM_URL}" \
    && java -Xmx4g -Xms1g -jar "/app/routing/data/graphhopper-web-${GH_VERSION}.jar" import /app/routing/config.yml \
    && rm -f /app/routing/data/nord-ovest-latest.osm.pbf

# 3. Copy backend solver, Google-Maps-style web UI, and entrypoint
COPY backend/ /app/backend/
COPY sandbox/ /app/sandbox/
COPY deploy/entrypoint.sh /app/deploy/entrypoint.sh
RUN chmod +x /app/deploy/entrypoint.sh

ENV PORT=8080
ENV GRAPHHOPPER_URL=http://127.0.0.1:8989
EXPOSE 8080

ENTRYPOINT ["/app/deploy/entrypoint.sh"]
