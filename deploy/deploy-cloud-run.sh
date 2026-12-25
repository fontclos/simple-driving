#!/usr/bin/env bash
set -euo pipefail

PROJECT_ID="${1:-$(gcloud config get-value project 2>/dev/null || true)}"
REGION="${2:-europe-west8}"
REPO="simple-driving"
SERVICE="simple-driving"

if [ -z "$PROJECT_ID" ] || [ "$PROJECT_ID" = "(unset)" ]; then
  echo "Usage: ./deploy/deploy-cloud-run.sh <GCP_PROJECT_ID> [REGION]"
  echo "Example: ./deploy/deploy-cloud-run.sh my-simple-driving-project europe-west8"
  exit 1
fi

echo "==> Project: $PROJECT_ID | Region: $REGION (Milan)"
gcloud config set project "$PROJECT_ID" >/dev/null

echo "==> Enabling Cloud Build, Artifact Registry, and Cloud Run APIs..."
gcloud services enable \
  cloudbuild.googleapis.com \
  artifactregistry.googleapis.com \
  run.googleapis.com

echo "==> Ensuring Artifact Registry repo '$REPO' exists in $REGION..."
if ! gcloud artifacts repositories describe "$REPO" --location="$REGION" >/dev/null 2>&1; then
  gcloud artifacts repositories create "$REPO" \
    --repository-format=docker \
    --location="$REGION" \
    --description="Simple Driving container images"
fi

echo "==> Granting Cloud Build service account permission to deploy to Cloud Run..."
PROJECT_NUMBER="$(gcloud projects describe "$PROJECT_ID" --format='value(projectNumber)')"
CB_SA="${PROJECT_NUMBER}@cloudbuild.gserviceaccount.com"
COMPUTE_SA="${PROJECT_NUMBER}-compute@developer.gserviceaccount.com"
for SA in "$CB_SA" "$COMPUTE_SA"; do
  for ROLE in roles/run.admin roles/iam.serviceAccountUser roles/artifactregistry.writer roles/logging.logWriter; do
    gcloud projects add-iam-policy-binding "$PROJECT_ID" \
      --member="serviceAccount:${SA}" \
      --role="${ROLE}" --quiet >/dev/null 2>&1 || true
  done
done

echo "==> Building Northern Italy GraphHopper + FastAPI image in Cloud Build (~6-8 min) and deploying to Cloud Run..."
gcloud builds submit \
  --config=cloudbuild.yaml \
  --substitutions="_REGION=${REGION},_REPO=${REPO},_SERVICE=${SERVICE}" \
  .

URL="$(gcloud run services describe "$SERVICE" --region="$REGION" --format='value(status.url)')"
echo ""
echo "=========================================================="
echo "Simple Driving is live!"
echo "Portal: $URL"
echo "Admin:  $URL/admin"
echo "Health: $URL/api/health"
echo "=========================================================="
