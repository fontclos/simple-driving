# Self-contained Simple Driving (Piemonte / Nord-Ovest) container for GCP Cloud Run
# Pre-imports the GraphHopper 11.1 graph during image build so Cloud Run cold starts take ~4-6s.
FROM eclipse-temurin:21-jre-noble

ARG GH_VERSION=11.1
ARG OSM_URL=https://download.geofabrik.de/europe/italy/nord-ovest-latest.osm.pbf

RUN apt-get update \
    && apt-get install -y --no-install-recommends python3 python3-venv python3-pip curl ca-certificates \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

# Install Python backend dependencies
COPY backend/requirements.txt /app/backend/requirements.txt
RUN python3 -m venv /app/backend/.venv \
    && /app/backend/.venv/bin/pip install --no-cache-dir --upgrade pip \
    && /app/backend/.venv/bin/pip install --no-cache-dir -r /app/backend/requirements.txt

# Copy routing config, backend solver, sandbox UI, and entrypoint
COPY routing/config.yml /app/routing/config.yml
COPY backend/ /app/backend/
COPY sandbox/ /app/sandbox/
COPY deploy/entrypoint.sh /app/deploy/entrypoint.sh
RUN chmod +x /app/deploy/entrypoint.sh && mkdir -p /app/routing/data /app/routing/custom_models

# Download GraphHopper + Nord-Ovest (Piemonte) OSM PBF, import graph-cache, and delete PBF
# in the same layer so the final image only keeps the compact ~220 MB cached graph.
RUN curl -fL -o "/app/routing/data/graphhopper-web-${GH_VERSION}.jar" \
      "https://github.com/graphhopper/graphhopper/releases/download/${GH_VERSION}/graphhopper-web-${GH_VERSION}.jar" \
    && curl -fL -o /app/routing/data/nord-ovest-latest.osm.pbf "${OSM_URL}" \
    && java -Xmx4g -Xms1g -jar "/app/routing/data/graphhopper-web-${GH_VERSION}.jar" import /app/routing/config.yml \
    && rm -f /app/routing/data/nord-ovest-latest.osm.pbf

ENV PORT=8080
ENV GRAPHHOPPER_URL=http://127.0.0.1:8989
EXPOSE 8080

ENTRYPOINT ["/app/deploy/entrypoint.sh"]
