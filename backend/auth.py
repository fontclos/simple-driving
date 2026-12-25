from __future__ import annotations

import base64
import csv
import hashlib
import hmac
import io
import json
import os
import re
import secrets
import threading
import time
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import httpx
from fastapi import HTTPException, Request, Response

SESSION_COOKIE_NAME = "sd_session"
SESSION_TTL_SECONDS = int(os.environ.get("AUTH_SESSION_TTL_DAYS", "30")) * 86400
WHITELIST_OBJECT_NAME = "whitelist.json"
_WHITELIST_REFRESH_INTERVAL_S = 60.0

_EMAIL_RE = re.compile(r"^[a-z0-9._%+\-]+@[a-z0-9.\-]+\.[a-z]{2,}$")
_EMAIL_FIND_RE = re.compile(r"[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}")

# Ephemeral fallback secret for local dev only (Cloud Run mounts Secret Manager AUTH_SESSION_SECRET)
_EPHEMERAL_SECRET = secrets.token_urlsafe(48)

_AUTH_CLIENT: httpx.AsyncClient | None = None


def _get_auth_client() -> httpx.AsyncClient:
    global _AUTH_CLIENT
    if _AUTH_CLIENT is None or _AUTH_CLIENT.is_closed:
        _AUTH_CLIENT = httpx.AsyncClient(timeout=10.0)
    return _AUTH_CLIENT


def get_google_client_id() -> str:
    return os.environ.get("GOOGLE_OAUTH_CLIENT_ID", "").strip()


def get_owner_email() -> str:
    return os.environ.get("AUTH_OWNER_EMAIL", "").strip().lower()


def get_session_secret() -> str:
    return os.environ.get("AUTH_SESSION_SECRET", "").strip() or _EPHEMERAL_SECRET


def get_whitelist_bucket() -> str:
    return os.environ.get("AUTH_WHITELIST_BUCKET", "").strip()


def is_auth_enabled() -> bool:
    """Auth is enforced whenever GOOGLE_OAUTH_CLIENT_ID is configured."""
    return bool(get_google_client_id())


def normalize_email(raw: str | None) -> str | None:
    if not raw:
        return None
    val = raw.strip().lower()
    return val if _EMAIL_RE.match(val) else None


@dataclass
class AuthUser:
    email: str
    name: str
    picture: str
    is_owner: bool


def _b64u_encode(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def _b64u_decode(text: str) -> bytes:
    pad = "=" * ((4 - len(text) % 4) % 4)
    return base64.urlsafe_b64decode(text + pad)


def sign_session_token(email: str, name: str = "", picture: str = "", ttl_s: int = SESSION_TTL_SECONDS) -> str:
    payload = {
        "email": email.strip().lower(),
        "name": name[:120],
        "picture": picture[:500],
        "exp": int(time.time()) + ttl_s,
    }
    raw = _b64u_encode(json.dumps(payload, separators=(",", ":")).encode("utf-8"))
    sig = hmac.new(get_session_secret().encode("utf-8"), raw.encode("ascii"), hashlib.sha256).digest()
    return f"{raw}.{_b64u_encode(sig)}"


def verify_session_token(token: str | None) -> AuthUser | None:
    if not token or "." not in token:
        return None
    try:
        raw, sig_b64 = token.split(".", 1)
        expected = hmac.new(
            get_session_secret().encode("utf-8"),
            raw.encode("ascii"),
            hashlib.sha256,
        ).digest()
        provided = _b64u_decode(sig_b64)
        if not hmac.compare_digest(expected, provided):
            return None
        payload = json.loads(_b64u_decode(raw).decode("utf-8"))
        if int(payload.get("exp", 0)) <= int(time.time()):
            return None
        email = normalize_email(payload.get("email"))
        if not email:
            return None
        owner = get_owner_email()
        return AuthUser(
            email=email,
            name=str(payload.get("name") or email.split("@")[0]),
            picture=str(payload.get("picture") or ""),
            is_owner=bool(owner and email == owner),
        )
    except Exception:
        return None


def set_session_cookie(response: Response, request: Request, user: AuthUser) -> None:
    token = sign_session_token(user.email, user.name, user.picture)
    is_https = (
        request.url.scheme == "https"
        or request.headers.get("x-forwarded-proto", "").lower() == "https"
    )
    response.set_cookie(
        key=SESSION_COOKIE_NAME,
        value=token,
        max_age=SESSION_TTL_SECONDS,
        httponly=True,
        samesite="lax",
        secure=is_https,
        path="/",
    )


def clear_session_cookie(response: Response) -> None:
    response.delete_cookie(key=SESSION_COOKIE_NAME, path="/")


async def verify_google_id_token(credential: str) -> dict[str, Any]:
    """
    Verify a Google Identity Services ID token via Google's official tokeninfo endpoint
    and strictly validate audience, issuer, verified email, and expiry.
    """
    client_id = get_google_client_id()
    if not client_id:
        raise HTTPException(status_code=503, detail="Google SSO is not configured on this server.")

    if not credential or len(credential) < 20:
        raise HTTPException(status_code=400, detail="Missing Google credential.")

    client = _get_auth_client()
    try:
        resp = await client.get(
            "https://oauth2.googleapis.com/tokeninfo",
            params={"id_token": credential},
            timeout=6.0,
        )
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Could not verify Google sign-in: {exc}") from exc

    if resp.status_code != 200:
        raise HTTPException(status_code=401, detail="Invalid or expired Google sign-in token.")

    info = resp.json()
    if info.get("aud") != client_id:
        raise HTTPException(status_code=401, detail="Google token audience mismatch.")
    if info.get("iss") not in ("accounts.google.com", "https://accounts.google.com"):
        raise HTTPException(status_code=401, detail="Invalid Google token issuer.")
    if str(info.get("email_verified", "")).lower() != "true":
        raise HTTPException(status_code=403, detail="Your Google account email is not verified.")
    if int(info.get("exp", 0)) <= int(time.time()):
        raise HTTPException(status_code=401, detail="Google sign-in token has expired.")

    email = normalize_email(info.get("email"))
    if not email:
        raise HTTPException(status_code=400, detail="Google token did not include a valid email.")

    return {
        "email": email,
        "name": str(info.get("name") or email.split("@")[0]),
        "picture": str(info.get("picture") or ""),
    }


async def _get_gcp_metadata_token(client: httpx.AsyncClient) -> str | None:
    try:
        r = await client.get(
            "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token",
            headers={"Metadata-Flavor": "Google"},
            timeout=1.5,
        )
        if r.status_code == 200:
            return r.json().get("access_token")
    except Exception:
        pass
    return None


class WhitelistStore:
    """
    Persistent contact-based email whitelist backed by a private GCS bucket on Cloud Run
    (or an optional local JSON file in dev). Always authorizes AUTH_OWNER_EMAIL.
    """

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._synced_contacts: dict[str, str] = {}  # email -> display name
        self._manual_emails: set[str] = set()
        self._blocked_emails: set[str] = set()
        self._last_synced_utc: str | None = None
        self._last_loaded_mono: float | None = None

    def _to_payload_locked(self) -> dict[str, Any]:
        return {
            "synced_contacts": [
                {"email": e, "name": n}
                for e, n in sorted(self._synced_contacts.items())
            ],
            "manual_emails": sorted(self._manual_emails),
            "blocked_emails": sorted(self._blocked_emails),
            "last_synced_utc": self._last_synced_utc,
        }

    def _apply_payload_locked(self, data: dict[str, Any]) -> None:
        synced: dict[str, str] = {}
        for row in data.get("synced_contacts") or []:
            if isinstance(row, dict):
                e = normalize_email(row.get("email"))
                if e:
                    synced[e] = str(row.get("name") or "")
            elif isinstance(row, str):
                e = normalize_email(row)
                if e:
                    synced[e] = ""
        manual = {e for raw in (data.get("manual_emails") or []) if (e := normalize_email(raw))}
        blocked = {e for raw in (data.get("blocked_emails") or []) if (e := normalize_email(raw))}
        self._synced_contacts = synced
        self._manual_emails = manual
        self._blocked_emails = blocked
        self._last_synced_utc = data.get("last_synced_utc")

    async def ensure_loaded(self, *, force: bool = False) -> None:
        now = time.monotonic()
        with self._lock:
            if (
                not force
                and self._last_loaded_mono is not None
                and (now - self._last_loaded_mono) < _WHITELIST_REFRESH_INTERVAL_S
            ):
                return

        bucket = get_whitelist_bucket()
        local_file = os.environ.get("AUTH_WHITELIST_FILE", "").strip()
        loaded_data: dict[str, Any] | None = None

        if bucket:
            client = _get_auth_client()
            token = await _get_gcp_metadata_token(client)
            if token:
                url = f"https://storage.googleapis.com/storage/v1/b/{bucket}/o/{WHITELIST_OBJECT_NAME}?alt=media"
                try:
                    r = await client.get(url, headers={"Authorization": f"Bearer {token}"}, timeout=4.0)
                    if r.status_code == 200:
                        loaded_data = r.json()
                except Exception as exc:
                    print(f"[auth] Failed reading whitelist from GCS: {exc}", flush=True)
        elif local_file and Path(local_file).exists():
            try:
                loaded_data = json.loads(Path(local_file).read_text(encoding="utf-8"))
            except Exception as exc:
                print(f"[auth] Failed reading local whitelist: {exc}", flush=True)

        with self._lock:
            if loaded_data is not None:
                self._apply_payload_locked(loaded_data)
            self._last_loaded_mono = time.monotonic()

    async def save(self) -> None:
        with self._lock:
            payload_bytes = json.dumps(self._to_payload_locked(), indent=2).encode("utf-8")

        bucket = get_whitelist_bucket()
        local_file = os.environ.get("AUTH_WHITELIST_FILE", "").strip()

        if bucket:
            client = _get_auth_client()
            token = await _get_gcp_metadata_token(client)
            if not token:
                raise RuntimeError("Could not obtain GCP metadata token to persist whitelist to GCS.")
            url = (
                f"https://storage.googleapis.com/upload/storage/v1/b/{bucket}/o"
                f"?uploadType=media&name={WHITELIST_OBJECT_NAME}"
            )
            r = await client.post(
                url,
                content=payload_bytes,
                headers={
                    "Authorization": f"Bearer {token}",
                    "Content-Type": "application/json",
                },
                timeout=6.0,
            )
            if r.status_code not in (200, 201):
                raise RuntimeError(f"Failed saving whitelist to GCS (HTTP {r.status_code}): {r.text[:200]}")
        elif local_file:
            Path(local_file).parent.mkdir(parents=True, exist_ok=True)
            Path(local_file).write_bytes(payload_bytes)

    def is_allowed(self, email: str | None) -> bool:
        norm = normalize_email(email)
        if not norm:
            return False
        owner = get_owner_email()
        if owner and norm == owner:
            return True
        with self._lock:
            if norm in self._blocked_emails:
                return False
            return norm in self._manual_emails or norm in self._synced_contacts

    def replace_synced_contacts(self, contacts: dict[str, str]) -> dict[str, Any]:
        cleaned: dict[str, str] = {}
        owner = get_owner_email()
        for raw_email, name in contacts.items():
            e = normalize_email(raw_email)
            if e and e != owner:
                cleaned[e] = name.strip()[:80]
        now_iso = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        with self._lock:
            self._synced_contacts = cleaned
            self._last_synced_utc = now_iso
        return self.summary()

    def add_manual_email(self, raw_email: str) -> str:
        e = normalize_email(raw_email)
        if not e:
            raise HTTPException(status_code=400, detail="Enter a valid email address.")
        with self._lock:
            self._blocked_emails.discard(e)
            if e != get_owner_email():
                self._manual_emails.add(e)
        return e

    def remove_email(self, raw_email: str) -> str:
        e = normalize_email(raw_email)
        if not e:
            raise HTTPException(status_code=400, detail="Enter a valid email address.")
        if e == get_owner_email():
            raise HTTPException(status_code=400, detail="Cannot remove the owner account.")
        with self._lock:
            self._manual_emails.discard(e)
            if e in self._synced_contacts:
                self._blocked_emails.add(e)
        return e

    def summary(self) -> dict[str, Any]:
        owner = get_owner_email()
        with self._lock:
            active_synced = {
                e: n for e, n in self._synced_contacts.items() if e not in self._blocked_emails
            }
            all_allowed = set(active_synced.keys()) | self._manual_emails
            if owner:
                all_allowed.add(owner)
            contacts_preview = [
                {"email": e, "name": active_synced[e]}
                for e in sorted(active_synced.keys())[:200]
            ]
            return {
                "owner_email": owner,
                "synced_count": len(active_synced),
                "manual_count": len(self._manual_emails),
                "blocked_count": len(self._blocked_emails),
                "total_allowed": len(all_allowed),
                "last_synced_utc": self._last_synced_utc,
                "manual_emails": sorted(self._manual_emails),
                "blocked_emails": sorted(self._blocked_emails),
                "synced_preview": contacts_preview,
            }


WHITELIST = WhitelistStore()


async def fetch_google_contacts(access_token: str) -> dict[str, str]:
    """
    Fetch all contact email addresses from Google People API using the owner's
    short-lived `contacts.readonly` OAuth access token.
    """
    if not access_token or len(access_token) < 15:
        raise HTTPException(status_code=400, detail="Missing Google Contacts access token.")

    client = _get_auth_client()
    headers = {"Authorization": f"Bearer {access_token}"}

    # Verify the token belongs to the configured owner account (if AUTH_OWNER_EMAIL is set)
    owner = get_owner_email()
    if owner:
        try:
            r_me = await client.get(
                "https://www.googleapis.com/oauth2/v3/userinfo",
                headers=headers,
                timeout=6.0,
            )
            if r_me.status_code == 200:
                tok_email = normalize_email(r_me.json().get("email"))
                if tok_email and tok_email != owner:
                    raise HTTPException(
                        status_code=403,
                        detail=f"Please authorize Google Contacts using the owner account ({owner}).",
                    )
        except HTTPException:
            raise
        except Exception:
            pass

    contacts: dict[str, str] = {}
    page_token: str | None = None
    for _ in range(15):  # Up to 15,000 contacts
        params: dict[str, Any] = {
            "personFields": "names,emailAddresses",
            "pageSize": 1000,
        }
        if page_token:
            params["pageToken"] = page_token
        resp = await client.get(
            "https://people.googleapis.com/v1/people/me/connections",
            headers=headers,
            params=params,
            timeout=10.0,
        )
        if resp.status_code == 401:
            raise HTTPException(status_code=401, detail="Google Contacts authorization expired — please try again.")
        if resp.status_code == 403:
            raise HTTPException(
                status_code=403,
                detail="Google People API permission denied. Ensure contacts access was granted.",
            )
        if resp.status_code != 200:
            raise HTTPException(
                status_code=502,
                detail=f"Google Contacts sync failed (HTTP {resp.status_code}): {resp.text[:160]}",
            )
        data = resp.json()
        for person in data.get("connections") or []:
            names = person.get("names") or []
            display_name = str(names[0].get("displayName") or "") if names else ""
            for em in person.get("emailAddresses") or []:
                e = normalize_email(em.get("value"))
                if e and e not in contacts:
                    contacts[e] = display_name
        page_token = data.get("nextPageToken")
        if not page_token:
            break

    return contacts


def parse_contacts_csv(csv_text: str) -> dict[str, str]:
    """Parse emails and names from a Google Contacts CSV export (fallback/offline sync)."""
    contacts: dict[str, str] = {}
    reader = csv.DictReader(io.StringIO(csv_text))
    if reader.fieldnames:
        for row in reader:
            name = (
                (row.get("Name") or "")
                or f"{row.get('First Name', '')} {row.get('Last Name', '')}".strip()
            ).strip()
            for val in row.values():
                if not val:
                    continue
                for match in _EMAIL_FIND_RE.findall(str(val)):
                    e = normalize_email(match)
                    if e and e not in contacts:
                        contacts[e] = name
    else:
        for match in _EMAIL_FIND_RE.findall(csv_text):
            e = normalize_email(match)
            if e and e not in contacts:
                contacts[e] = ""
    return contacts


async def get_optional_user(request: Request) -> AuthUser | None:
    if not is_auth_enabled():
        return None
    await WHITELIST.ensure_loaded()
    user = verify_session_token(request.cookies.get(SESSION_COOKIE_NAME))
    if user is None:
        return None
    if not WHITELIST.is_allowed(user.email):
        return None
    return user


async def require_user(request: Request) -> AuthUser | None:
    """FastAPI dependency protecting API endpoints when Google SSO is configured."""
    if not is_auth_enabled():
        return None
    await WHITELIST.ensure_loaded()
    user = verify_session_token(request.cookies.get(SESSION_COOKIE_NAME))
    if user is None:
        raise HTTPException(status_code=401, detail="Sign in with Google to use Simple Driving.")
    if not WHITELIST.is_allowed(user.email):
        raise HTTPException(
            status_code=403,
            detail="Your account is not on the Simple Driving contacts whitelist.",
        )
    return user


async def require_owner(request: Request) -> AuthUser:
    """FastAPI dependency restricting contacts sync & whitelist management to the owner."""
    if not is_auth_enabled():
        raise HTTPException(status_code=400, detail="Google SSO is not enabled.")
    user = await require_user(request)
    if user is None or not user.is_owner:
        raise HTTPException(status_code=403, detail="Only the app owner can manage the contacts whitelist.")
    return user
