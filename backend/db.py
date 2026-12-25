from __future__ import annotations

import os
import threading
import time
import urllib.parse
from datetime import datetime, timezone
from typing import Any

import httpx

FIRESTORE_API_BASE = "https://firestore.googleapis.com/v1"


def _encode_value(val: Any) -> dict[str, Any]:
    if val is None:
        return {"nullValue": None}
    if isinstance(val, bool):
        return {"booleanValue": val}
    if isinstance(val, int):
        return {"integerValue": str(val)}
    if isinstance(val, float):
        return {"doubleValue": val}
    if isinstance(val, str):
        return {"stringValue": val}
    if isinstance(val, list):
        return {"arrayValue": {"values": [_encode_value(v) for v in val]}}
    if isinstance(val, dict):
        return {"mapValue": {"fields": {str(k): _encode_value(v) for k, v in val.items()}}}
    return {"stringValue": str(val)}


def _decode_value(raw: dict[str, Any]) -> Any:
    if "nullValue" in raw:
        return None
    if "booleanValue" in raw:
        return bool(raw["booleanValue"])
    if "integerValue" in raw:
        return int(raw["integerValue"])
    if "doubleValue" in raw:
        return float(raw["doubleValue"])
    if "stringValue" in raw:
        return str(raw["stringValue"])
    if "timestampValue" in raw:
        return str(raw["timestampValue"])
    if "arrayValue" in raw:
        return [_decode_value(v) for v in raw["arrayValue"].get("values", [])]
    if "mapValue" in raw:
        return {k: _decode_value(v) for k, v in raw["mapValue"].get("fields", {}).items()}
    return None


def _encode_doc(data: dict[str, Any]) -> dict[str, Any]:
    return {"fields": {str(k): _encode_value(v) for k, v in data.items()}}


def _decode_doc(doc: dict[str, Any]) -> dict[str, Any]:
    fields = doc.get("fields") or {}
    out = {k: _decode_value(v) for k, v in fields.items()}
    name = doc.get("name", "")
    if name and "_id" not in out:
        out["_id"] = name.rsplit("/", 1)[-1]
    return out


class FirestoreStore:
    """
    Lightweight async Firestore Native REST client with zero heavy gRPC dependencies.
    Authenticates automatically via GCP Metadata Server on Cloud Run (using the
    Cloud Run service account's `roles/datastore.user`), and falls back transparently
    to an in-memory store when running locally without GCP credentials.
    """

    def __init__(self) -> None:
        self._client: httpx.AsyncClient | None = None
        self._lock = threading.Lock()
        self._project_id: str | None = (
            os.environ.get("FIRESTORE_PROJECT_ID", "").strip()
            or os.environ.get("GOOGLE_CLOUD_PROJECT", "").strip()
            or None
        )
        self._access_token: str | None = None
        self._token_exp_mono: float = 0.0
        self._metadata_checked = False
        self._use_memory = os.environ.get("FIRESTORE_FORCE_MEMORY", "").strip().lower() in ("1", "true", "yes")
        self._mem: dict[str, dict[str, dict[str, Any]]] = {}

    def _get_client(self) -> httpx.AsyncClient:
        if self._client is None or self._client.is_closed:
            self._client = httpx.AsyncClient(timeout=8.0)
        return self._client

    async def _ensure_gcp_auth(self) -> tuple[str, str] | None:
        if self._use_memory:
            return None

        now = time.monotonic()
        with self._lock:
            if self._project_id and self._access_token and now < self._token_exp_mono:
                return self._project_id, self._access_token

        client = self._get_client()
        meta_hdr = {"Metadata-Flavor": "Google"}
        try:
            proj = self._project_id
            if not proj:
                r_proj = await client.get(
                    "http://metadata.google.internal/computeMetadata/v1/project/project-id",
                    headers=meta_hdr,
                    timeout=1.2,
                )
                if r_proj.status_code != 200:
                    raise RuntimeError("No GCP metadata server")
                proj = r_proj.text.strip()

            r_tok = await client.get(
                "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token",
                headers=meta_hdr,
                timeout=1.2,
            )
            if r_tok.status_code != 200:
                raise RuntimeError("No GCP metadata token")
            tok_data = r_tok.json()
            token = tok_data.get("access_token")
            expires_in = int(tok_data.get("expires_in", 300))
            if not token:
                raise RuntimeError("Empty access_token")

            with self._lock:
                self._project_id = proj
                self._access_token = token
                self._token_exp_mono = time.monotonic() + max(30, expires_in - 60)
                self._metadata_checked = True
            return proj, token
        except Exception:
            if not self._metadata_checked:
                self._use_memory = True
            return None

    def _doc_path(self, project_id: str, collection: str, doc_id: str) -> str:
        safe_id = urllib.parse.quote(doc_id, safe="")
        return f"projects/{project_id}/databases/(default)/documents/{collection}/{safe_id}"

    @property
    def is_memory_mode(self) -> bool:
        return self._use_memory

    async def get_doc(self, collection: str, doc_id: str) -> dict[str, Any] | None:
        auth = await self._ensure_gcp_auth()
        if auth is None:
            with self._lock:
                doc = self._mem.get(collection, {}).get(doc_id)
                return dict(doc) if doc is not None else None

        project_id, token = auth
        url = f"{FIRESTORE_API_BASE}/{self._doc_path(project_id, collection, doc_id)}"
        resp = await self._get_client().get(url, headers={"Authorization": f"Bearer {token}"})
        if resp.status_code == 404:
            return None
        if resp.status_code != 200:
            raise RuntimeError(f"Firestore get_doc failed ({resp.status_code}): {resp.text[:200]}")
        return _decode_doc(resp.json())

    async def set_doc(
        self,
        collection: str,
        doc_id: str,
        data: dict[str, Any],
        *,
        merge: bool = False,
    ) -> dict[str, Any]:
        clean = {k: v for k, v in data.items() if k != "_id"}
        auth = await self._ensure_gcp_auth()
        if auth is None:
            with self._lock:
                col = self._mem.setdefault(collection, {})
                if merge and doc_id in col:
                    merged = dict(col[doc_id])
                    merged.update(clean)
                    merged["_id"] = doc_id
                    col[doc_id] = merged
                else:
                    row = dict(clean)
                    row["_id"] = doc_id
                    col[doc_id] = row
                return dict(col[doc_id])

        project_id, token = auth
        url = f"{FIRESTORE_API_BASE}/{self._doc_path(project_id, collection, doc_id)}"
        params: list[tuple[str, str]] = []
        if merge and clean:
            for k in clean.keys():
                params.append(("updateMask.fieldPaths", k))
        resp = await self._get_client().patch(
            url,
            params=params,
            headers={"Authorization": f"Bearer {token}"},
            json=_encode_doc(clean),
        )
        if resp.status_code != 200:
            raise RuntimeError(f"Firestore set_doc failed ({resp.status_code}): {resp.text[:200]}")
        return _decode_doc(resp.json())

    async def delete_doc(self, collection: str, doc_id: str) -> None:
        auth = await self._ensure_gcp_auth()
        if auth is None:
            with self._lock:
                self._mem.get(collection, {}).pop(doc_id, None)
            return

        project_id, token = auth
        url = f"{FIRESTORE_API_BASE}/{self._doc_path(project_id, collection, doc_id)}"
        resp = await self._get_client().delete(url, headers={"Authorization": f"Bearer {token}"})
        if resp.status_code not in (200, 204, 404):
            raise RuntimeError(f"Firestore delete_doc failed ({resp.status_code}): {resp.text[:200]}")

    async def list_docs(self, collection: str, *, page_size: int = 200) -> list[dict[str, Any]]:
        auth = await self._ensure_gcp_auth()
        if auth is None:
            with self._lock:
                return [dict(v) for v in self._mem.get(collection, {}).values()]

        project_id, token = auth
        url = f"{FIRESTORE_API_BASE}/projects/{project_id}/databases/(default)/documents/{collection}"
        out: list[dict[str, Any]] = []
        page_token: str | None = None
        for _ in range(5):
            params: dict[str, Any] = {"pageSize": min(page_size, 300)}
            if page_token:
                params["pageToken"] = page_token
            resp = await self._get_client().get(
                url,
                params=params,
                headers={"Authorization": f"Bearer {token}"},
            )
            if resp.status_code == 404:
                return []
            if resp.status_code != 200:
                raise RuntimeError(f"Firestore list_docs failed ({resp.status_code}): {resp.text[:200]}")
            body = resp.json()
            for doc in body.get("documents", []):
                out.append(_decode_doc(doc))
            page_token = body.get("nextPageToken")
            if not page_token or len(out) >= page_size:
                break
        return out[:page_size]

    async def increment_fields(
        self,
        collection: str,
        doc_id: str,
        increments: dict[str, int | float],
        *,
        set_fields: dict[str, Any] | None = None,
    ) -> None:
        """Atomically increment numeric KPI fields on a document (creating it if missing)."""
        if not increments and not set_fields:
            return
        auth = await self._ensure_gcp_auth()
        if auth is None:
            with self._lock:
                col = self._mem.setdefault(collection, {})
                row = dict(col.get(doc_id, {"_id": doc_id}))
                for k, delta in increments.items():
                    cur = row.get(k, 0)
                    row[k] = (cur if isinstance(cur, (int, float)) else 0) + delta
                if set_fields:
                    row.update(set_fields)
                row["_id"] = doc_id
                col[doc_id] = row
            return

        project_id, token = auth
        doc_name = self._doc_path(project_id, collection, doc_id)
        writes: list[dict[str, Any]] = []

        if set_fields:
            writes.append(
                {
                    "update": {
                        "name": doc_name,
                        "fields": {k: _encode_value(v) for k, v in set_fields.items()},
                    },
                    "updateMask": {"fieldPaths": list(set_fields.keys())},
                }
            )

        transforms = []
        for field_path, delta in increments.items():
            if isinstance(delta, int):
                transforms.append({"fieldPath": field_path, "increment": {"integerValue": str(delta)}})
            else:
                transforms.append({"fieldPath": field_path, "increment": {"doubleValue": float(delta)}})
        if transforms:
            writes.append(
                {
                    "transform": {
                        "document": doc_name,
                        "fieldTransforms": transforms,
                    }
                }
            )

        commit_url = f"{FIRESTORE_API_BASE}/projects/{project_id}/databases/(default)/documents:commit"
        resp = await self._get_client().post(
            commit_url,
            headers={"Authorization": f"Bearer {token}"},
            json={"writes": writes},
        )
        if resp.status_code != 200:
            raise RuntimeError(f"Firestore commit failed ({resp.status_code}): {resp.text[:200]}")


def utc_now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


DB = FirestoreStore()
