#!/usr/bin/env bash
# Build signed Simple Driving Android App Bundle (.aab for Google Play Internal Testing)
# + signed APK backup, upload APK to private GCS bucket, and register release via Admin API.
#
# Required env vars:
#   APP_VERSION_CODE   (e.g. 2)
#   APP_VERSION_NAME   (e.g. 1.0.1)
#   KEYSTORE_FILE      (path to release .jks keystore)
#   KEYSTORE_PASSWORD
#   KEY_ALIAS
#   KEY_PASSWORD
# Optional env vars:
#   BUILD_AAB          (set to "true" to also build & upload Play Store .aab with R8 + all ABIs)
#   ENABLE_R8          (set to "true" to run R8 shrinking/obfuscation; default false for fast builds)
#   ALL_ABIS           (set to "true" to bundle all CPU ABIs; default false -> arm64-v8a only)
#   GOOGLE_WEB_CLIENT_ID
#   APK_BUCKET         (GCS bucket name, e.g. simple-driving-apks-...)
#   API_BASE_URL       (e.g. https://simple-driving-....run.app)
#   ADMIN_BEARER_TOKEN (Admin Bearer JWT for POST /api/admin/releases)
#   PLAY_INTERNAL_URL  (Google Play Internal Testing opt-in URL)
#   CHANGELOG_EN / CHANGELOG_IT
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
ANDROID_DIR="${ROOT_DIR}/android"

: "${APP_VERSION_CODE:?Set APP_VERSION_CODE}"
: "${APP_VERSION_NAME:?Set APP_VERSION_NAME}"
: "${KEYSTORE_FILE:?Set KEYSTORE_FILE}"
: "${KEYSTORE_PASSWORD:?Set KEYSTORE_PASSWORD}"
: "${KEY_ALIAS:?Set KEY_ALIAS}"
: "${KEY_PASSWORD:?Set KEY_PASSWORD}"

BUILD_AAB="${BUILD_AAB:-false}"
GRADLE_TASKS=(testDebugUnitTest assembleRelease)
GRADLE_PROPS=(
  "-PAPP_VERSION_CODE=${APP_VERSION_CODE}"
  "-PAPP_VERSION_NAME=${APP_VERSION_NAME}"
)

if [ "$BUILD_AAB" = "true" ]; then
  GRADLE_TASKS+=(bundleRelease)
  GRADLE_PROPS+=("-PENABLE_R8=${ENABLE_R8:-true}" "-PALL_ABIS=${ALL_ABIS:-true}")
else
  [ -n "${ENABLE_R8:-}" ] && GRADLE_PROPS+=("-PENABLE_R8=${ENABLE_R8}")
  [ -n "${ALL_ABIS:-}" ] && GRADLE_PROPS+=("-PALL_ABIS=${ALL_ABIS}")
fi

echo "[release] Building Simple Driving v${APP_VERSION_NAME} (code ${APP_VERSION_CODE}) [tasks: ${GRADLE_TASKS[*]}]..."
(
  cd "$ANDROID_DIR"
  gradle "${GRADLE_TASKS[@]}" "${GRADLE_PROPS[@]}"
)

APK_PATH="${ANDROID_DIR}/app/build/outputs/apk/release/app-release.apk"
AAB_PATH="${ANDROID_DIR}/app/build/outputs/bundle/release/app-release.aab"
SHA256="$(sha256sum "$APK_PATH" | awk '{print $1}')"
GCS_OBJECT="simple-driving-v${APP_VERSION_NAME}-c${APP_VERSION_CODE}.apk"
AAB_OBJECT="bundles/simple-driving-v${APP_VERSION_NAME}-c${APP_VERSION_CODE}.aab"

if command -v apksigner >/dev/null 2>&1; then
  echo "[release] Verifying APK signature..."
  apksigner verify --print-certs "$APK_PATH"
fi

echo "[release] Built:"
echo "  APK (Direct download):       ${APK_PATH} ($(du -h "$APK_PATH" | awk '{print $1}'))"
[ "$BUILD_AAB" = "true" ] && echo "  AAB (Play Internal Testing): ${AAB_PATH}"
echo "  APK SHA-256:                 ${SHA256}"

if [ -n "${APK_BUCKET:-}" ]; then
  echo "[release] Uploading signed APK to gs://${APK_BUCKET}/${GCS_OBJECT}..."
  gcloud storage cp "$APK_PATH" "gs://${APK_BUCKET}/${GCS_OBJECT}" \
    --content-type="application/vnd.android.package-archive"
  if [ "$BUILD_AAB" = "true" ] && [ -f "$AAB_PATH" ]; then
    echo "[release] Uploading signed AAB to gs://${APK_BUCKET}/${AAB_OBJECT}..."
    gcloud storage cp "$AAB_PATH" "gs://${APK_BUCKET}/${AAB_OBJECT}" \
      --content-type="application/octet-stream"
  fi
fi

if [ -n "${API_BASE_URL:-}" ] && [ -n "${ADMIN_BEARER_TOKEN:-}" ]; then
  echo "[release] Registering release v${APP_VERSION_NAME} in ${API_BASE_URL}/api/admin/releases..."
  PAYLOAD="$(python3 -c '
import json, os, sys
print(json.dumps({
    "version_code": int(os.environ["APP_VERSION_CODE"]),
    "version_name": os.environ["APP_VERSION_NAME"],
    "gcs_object": sys.argv[1],
    "sha256": sys.argv[2],
    "changelog_en": os.environ.get("CHANGELOG_EN", ""),
    "changelog_it": os.environ.get("CHANGELOG_IT", ""),
    "play_internal_url": os.environ.get("PLAY_INTERNAL_URL", ""),
    "is_latest": True,
}))
' "$GCS_OBJECT" "$SHA256")"

  curl -fsS -X POST "${API_BASE_URL%/}/api/admin/releases" \
    -H "Authorization: Bearer ${ADMIN_BEARER_TOKEN}" \
    -H "Content-Type: application/json" \
    -d "$PAYLOAD"
  echo ""
fi

echo "[release] Done! Upload ${AAB_PATH} to Google Play Console -> Testing -> Internal testing."
