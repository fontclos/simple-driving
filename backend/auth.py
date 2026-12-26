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
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any

import httpx
from fastapi import HTTPException, Request, Response

from db import DB, utc_now_iso

SESSION_COOKIE_NAME = "sd_session"
SESSION_TTL_SECONDS = int(os.environ.get("AUTH_SESSION_TTL_DAYS", "30")) * 86400
MOBILE_ACCESS_TTL_SECONDS = 3600  # 1 hour
MOBILE_REFRESH_TTL_SECONDS = 30 * 86400  # 30 days
INVITE_TTL_DAYS = 7
RESET_TTL_HOURS = 1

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
    """Auth is enforced whenever GOOGLE_OAUTH_CLIENT_ID or AUTH_OWNER_EMAIL is configured."""
    return bool(get_google_client_id() or get_owner_email())


def normalize_email(raw: str | None) -> str | None:
    if not raw:
        return None
    val = raw.strip().lower()
    return val if _EMAIL_RE.match(val) else None


def _sha256_hex(raw: str) -> str:
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


def hash_password(password: str) -> str:
    """Hash a password with Python stdlib scrypt (zero external deps)."""
    if len(password) < 8:
        raise HTTPException(status_code=400, detail="Password must be at least 8 characters long.")
    if len(password) > 128:
        raise HTTPException(status_code=400, detail="Password is too long (max 128 characters).")
    salt = secrets.token_bytes(16)
    dk = hashlib.scrypt(password.encode("utf-8"), salt=salt, n=16384, r=8, p=1, dklen=32)
    return f"scrypt$16384$8$1${_b64u_encode(salt)}${_b64u_encode(dk)}"


def verify_password(password: str, stored_hash: str | None) -> bool:
    if not password or not stored_hash or not stored_hash.startswith("scrypt$"):
        return False
    try:
        parts = stored_hash.split("$")
        if len(parts) != 6:
            return False
        _, n_s, r_s, p_s, salt_b64, dk_b64 = parts
        salt = _b64u_decode(salt_b64)
        expected = _b64u_decode(dk_b64)
        actual = hashlib.scrypt(
            password.encode("utf-8"),
            salt=salt,
            n=int(n_s),
            r=int(r_s),
            p=int(p_s),
            dklen=len(expected),
        )
        return hmac.compare_digest(actual, expected)
    except Exception:
        return False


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


def sign_session_token(
    email: str,
    name: str = "",
    picture: str = "",
    ttl_s: int = SESSION_TTL_SECONDS,
    token_type: str = "session",
) -> str:
    payload = {
        "email": email.strip().lower(),
        "name": name[:120],
        "picture": picture[:500],
        "typ": token_type,
        "exp": int(time.time()) + ttl_s,
    }
    raw = _b64u_encode(json.dumps(payload, separators=(",", ":")).encode("utf-8"))
    sig = hmac.new(get_session_secret().encode("utf-8"), raw.encode("ascii"), hashlib.sha256).digest()
    return f"{raw}.{_b64u_encode(sig)}"


def verify_session_token(token: str | None, *, allowed_types: tuple[str, ...] = ("session", "access")) -> AuthUser | None:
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
        typ = str(payload.get("typ") or "session")
        if typ not in allowed_types:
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
    token = sign_session_token(user.email, user.name, user.picture, ttl_s=SESSION_TTL_SECONDS, token_type="session")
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


def _extract_bearer_token(request: Request) -> str | None:
    auth_hdr = request.headers.get("authorization", "")
    if auth_hdr.lower().startswith("bearer "):
        return auth_hdr[7:].strip() or None
    return None


async def verify_google_id_token(credential: str) -> dict[str, Any]:
    """
    Verify a Google Identity Services ID token (Web or Android) via Google's official
    tokeninfo endpoint and validate audience, issuer, verified email, and expiry.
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
    extra_ids = [
        cid.strip()
        for cid in os.environ.get("GOOGLE_OAUTH_EXTRA_CLIENT_IDS", "").split(",")
        if cid.strip()
    ]
    valid_audiences = {client_id, *extra_ids}
    if info.get("aud") not in valid_audiences:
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


# --- Firestore-backed User & Admin Invite Manager ---

class UserInviteManager:
    """
    Manages invited beta users, single-use email invite tokens, dual auth
    (Google SSO + scrypt email/password), password resets, and mobile refresh tokens
    in Firestore (`users`, `invites`, `password_resets`, `refresh_tokens`).
    """

    async def ensure_owner_record(self) -> None:
        owner = get_owner_email()
        if not owner:
            return
        try:
            existing = await DB.get_doc("users", owner)
            if not existing:
                await DB.set_doc(
                    "users",
                    owner,
                    {
                        "email": owner,
                        "name": owner.split("@")[0],
                        "role": "admin",
                        "status": "active",
                        "auth_providers": ["google"],
                        "created_at": utc_now_iso(),
                        "route_count_total": 0,
                    },
                )
            else:
                patch: dict[str, Any] = {}
                if not existing.get("email"):
                    patch["email"] = owner
                if not existing.get("name"):
                    patch["name"] = owner.split("@")[0]
                if existing.get("role") != "admin":
                    patch["role"] = "admin"
                if not existing.get("status"):
                    patch["status"] = "active"
                if not existing.get("created_at"):
                    patch["created_at"] = utc_now_iso()
                if patch:
                    await DB.set_doc("users", owner, patch, merge=True)
        except Exception as exc:
            print(f"[auth] ensure_owner_record skipped: {exc}", flush=True)

    async def get_user(self, email: str) -> dict[str, Any] | None:
        norm = normalize_email(email)
        if not norm:
            return None
        return await DB.get_doc("users", norm)

    async def is_active_user(self, email: str | None) -> bool:
        norm = normalize_email(email)
        if not norm:
            return False
        owner = get_owner_email()
        if owner and norm == owner:
            return True
        doc = await DB.get_doc("users", norm)
        if doc is not None:
            return doc.get("status", "active") == "active"
        # Legacy GCS whitelist compatibility during transition
        await WHITELIST.ensure_loaded()
        return WHITELIST.is_allowed(norm)

    async def create_invite(
        self,
        raw_email: str,
        *,
        invited_by: str,
        lang: str = "it",
    ) -> tuple[str, dict[str, Any]]:
        email = normalize_email(raw_email)
        if not email:
            raise HTTPException(status_code=400, detail="Enter a valid email address.")
        if email == get_owner_email():
            raise HTTPException(status_code=400, detail="The owner account already has full admin access.")

        existing_user = await DB.get_doc("users", email)
        if existing_user and existing_user.get("status", "active") == "active":
            raise HTTPException(status_code=409, detail="This user is already registered and active.")

        # Revoke any older pending invites for the same email
        all_invites = await DB.list_docs("invites", page_size=500)
        for inv in all_invites:
            if inv.get("email") == email and inv.get("status") == "pending":
                await DB.set_doc("invites", inv["_id"], {"status": "superseded"}, merge=True)

        raw_token = secrets.token_urlsafe(32)
        token_hash = _sha256_hex(raw_token)
        now_utc = datetime.now(timezone.utc)
        expires_at = (now_utc + timedelta(days=INVITE_TTL_DAYS)).strftime("%Y-%m-%dT%H:%M:%SZ")
        doc = {
            "token_hash": token_hash,
            "email": email,
            "invited_by": invited_by,
            "lang": "en" if lang == "en" else "it",
            "status": "pending",
            "created_at": utc_now_iso(),
            "expires_at": expires_at,
            "resent_count": 0,
        }
        await DB.set_doc("invites", token_hash, doc)
        return raw_token, doc

    async def verify_invite_token(self, raw_token: str) -> dict[str, Any]:
        if not raw_token or len(raw_token) < 16:
            raise HTTPException(status_code=404, detail="Invalid invite link.")
        token_hash = _sha256_hex(raw_token.strip())
        inv = await DB.get_doc("invites", token_hash)
        if not inv:
            raise HTTPException(status_code=404, detail="Invite link not found.")
        if inv.get("status") != "pending":
            raise HTTPException(status_code=410, detail="This invite link has already been used or revoked.")
        exp_str = str(inv.get("expires_at") or "")
        try:
            exp_dt = datetime.fromisoformat(exp_str.replace("Z", "+00:00"))
            if exp_dt <= datetime.now(timezone.utc):
                raise HTTPException(status_code=410, detail="This invite link has expired. Ask the admin to resend it.")
        except HTTPException:
            raise
        except Exception:
            pass
        return inv

    async def redeem_invite_with_password(self, raw_token: str, *, name: str, password: str) -> AuthUser:
        inv = await self.verify_invite_token(raw_token)
        email = str(inv["email"]).lower()
        pw_hash = hash_password(password)
        clean_name = name.strip()[:120] or email.split("@")[0]

        existing = await DB.get_doc("users", email) or {}
        providers = list(set(existing.get("auth_providers") or []) | {"password"})
        await DB.set_doc(
            "users",
            email,
            {
                "email": email,
                "name": clean_name,
                "picture": existing.get("picture", ""),
                "role": "admin" if email == get_owner_email() else "user",
                "status": "active",
                "auth_providers": sorted(providers),
                "password_hash": pw_hash,
                "created_at": existing.get("created_at") or utc_now_iso(),
                "last_seen_at": utc_now_iso(),
                "route_count_total": int(existing.get("route_count_total", 0)),
            },
        )
        await DB.set_doc(
            "invites",
            inv["token_hash"],
            {"status": "accepted", "accepted_at": utc_now_iso()},
            merge=True,
        )
        return AuthUser(email=email, name=clean_name, picture="", is_owner=(email == get_owner_email()))

    async def redeem_invite_with_google(self, raw_token: str, google_info: dict[str, Any]) -> AuthUser:
        inv = await self.verify_invite_token(raw_token)
        invited_email = str(inv["email"]).lower()
        google_email = str(google_info["email"]).lower()
        if google_email != invited_email:
            raise HTTPException(
                status_code=403,
                detail=f"This invite was issued for {invited_email}. Please sign in with that Google account or register with password.",
            )

        existing = await DB.get_doc("users", invited_email) or {}
        providers = list(set(existing.get("auth_providers") or []) | {"google"})
        name = str(google_info.get("name") or existing.get("name") or invited_email.split("@")[0])
        picture = str(google_info.get("picture") or existing.get("picture") or "")
        await DB.set_doc(
            "users",
            invited_email,
            {
                "email": invited_email,
                "name": name,
                "picture": picture,
                "role": "admin" if invited_email == get_owner_email() else "user",
                "status": "active",
                "auth_providers": sorted(providers),
                "password_hash": existing.get("password_hash"),
                "created_at": existing.get("created_at") or utc_now_iso(),
                "last_seen_at": utc_now_iso(),
                "route_count_total": int(existing.get("route_count_total", 0)),
            },
        )
        await DB.set_doc(
            "invites",
            inv["token_hash"],
            {"status": "accepted", "accepted_at": utc_now_iso()},
            merge=True,
        )
        return AuthUser(email=invited_email, name=name, picture=picture, is_owner=(invited_email == get_owner_email()))

    async def authenticate_password(self, raw_email: str, password: str) -> AuthUser:
        email = normalize_email(raw_email)
        if not email or not password:
            raise HTTPException(status_code=401, detail="Invalid email or password.")
        doc = await DB.get_doc("users", email)
        if not doc or not verify_password(password, doc.get("password_hash")):
            raise HTTPException(status_code=401, detail="Invalid email or password.")
        if doc.get("status", "active") != "active":
            raise HTTPException(status_code=403, detail="This account has been disabled by the administrator.")
        await DB.set_doc("users", email, {"last_seen_at": utc_now_iso()}, merge=True)
        return AuthUser(
            email=email,
            name=str(doc.get("name") or email.split("@")[0]),
            picture=str(doc.get("picture") or ""),
            is_owner=(email == get_owner_email()),
        )

    async def create_password_reset(self, raw_email: str) -> tuple[str | None, str | None]:
        email = normalize_email(raw_email)
        if not email:
            return None, None
        doc = await DB.get_doc("users", email)
        if not doc or doc.get("status", "active") != "active":
            return None, None
        raw_token = secrets.token_urlsafe(32)
        token_hash = _sha256_hex(raw_token)
        exp = (datetime.now(timezone.utc) + timedelta(hours=RESET_TTL_HOURS)).strftime("%Y-%m-%dT%H:%M:%SZ")
        await DB.set_doc(
            "password_resets",
            token_hash,
            {"email": email, "expires_at": exp, "used": False, "created_at": utc_now_iso()},
        )
        return raw_token, email

    async def complete_password_reset(self, raw_token: str, new_password: str) -> str:
        token_hash = _sha256_hex(raw_token.strip())
        rec = await DB.get_doc("password_resets", token_hash)
        if not rec or rec.get("used"):
            raise HTTPException(status_code=400, detail="Invalid or already-used password reset link.")
        exp_dt = datetime.fromisoformat(str(rec["expires_at"]).replace("Z", "+00:00"))
        if exp_dt <= datetime.now(timezone.utc):
            raise HTTPException(status_code=400, detail="Password reset link has expired.")
        email = str(rec["email"]).lower()
        pw_hash = hash_password(new_password)
        existing = await DB.get_doc("users", email) or {}
        providers = list(set(existing.get("auth_providers") or []) | {"password"})
        await DB.set_doc(
            "users",
            email,
            {"password_hash": pw_hash, "auth_providers": sorted(providers), "updated_at": utc_now_iso()},
            merge=True,
        )
        await DB.set_doc("password_resets", token_hash, {"used": True}, merge=True)
        return email

    async def issue_mobile_tokens(self, user: AuthUser) -> dict[str, Any]:
        access_token = sign_session_token(
            user.email,
            user.name,
            user.picture,
            ttl_s=MOBILE_ACCESS_TTL_SECONDS,
            token_type="access",
        )
        raw_refresh = secrets.token_urlsafe(40)
        refresh_hash = _sha256_hex(raw_refresh)
        exp = (datetime.now(timezone.utc) + timedelta(seconds=MOBILE_REFRESH_TTL_SECONDS)).strftime("%Y-%m-%dT%H:%M:%SZ")
        await DB.set_doc(
            "refresh_tokens",
            refresh_hash,
            {
                "email": user.email,
                "name": user.name,
                "picture": user.picture,
                "expires_at": exp,
                "revoked": False,
                "created_at": utc_now_iso(),
            },
        )
        return {
            "access_token": access_token,
            "refresh_token": raw_refresh,
            "token_type": "Bearer",
            "expires_in": MOBILE_ACCESS_TTL_SECONDS,
        }

    async def rotate_refresh_token(self, raw_refresh: str) -> tuple[AuthUser, dict[str, Any]]:
        if not raw_refresh or len(raw_refresh) < 20:
            raise HTTPException(status_code=401, detail="Invalid refresh token.")
        r_hash = _sha256_hex(raw_refresh.strip())
        rec = await DB.get_doc("refresh_tokens", r_hash)
        if not rec or rec.get("revoked"):
            raise HTTPException(status_code=401, detail="Refresh token is invalid or revoked.")
        exp_dt = datetime.fromisoformat(str(rec["expires_at"]).replace("Z", "+00:00"))
        if exp_dt <= datetime.now(timezone.utc):
            raise HTTPException(status_code=401, detail="Refresh token expired — please sign in again.")
        email = str(rec["email"]).lower()
        if not await self.is_active_user(email):
            raise HTTPException(status_code=403, detail="Account is disabled or not authorized.")
        # Rotate: revoke old refresh token and mint fresh pair
        await DB.set_doc("refresh_tokens", r_hash, {"revoked": True}, merge=True)
        user = AuthUser(
            email=email,
            name=str(rec.get("name") or email.split("@")[0]),
            picture=str(rec.get("picture") or ""),
            is_owner=(email == get_owner_email()),
        )
        tokens = await self.issue_mobile_tokens(user)
        return user, tokens

    async def revoke_refresh_token(self, raw_refresh: str) -> None:
        if not raw_refresh:
            return
        r_hash = _sha256_hex(raw_refresh.strip())
        await DB.set_doc("refresh_tokens", r_hash, {"revoked": True}, merge=True)

    async def list_invites(self) -> list[dict[str, Any]]:
        rows = await DB.list_docs("invites", page_size=500)
        rows.sort(key=lambda r: str(r.get("created_at", "")), reverse=True)
        return rows

    async def revoke_invite(self, token_hash: str) -> None:
        await DB.set_doc("invites", token_hash, {"status": "revoked", "revoked_at": utc_now_iso()}, merge=True)

    async def list_users(self) -> list[dict[str, Any]]:
        await self.ensure_owner_record()
        owner = get_owner_email()
        rows = await DB.list_docs("users", page_size=500)
        sanitized = []
        for r in rows:
            item = {k: v for k, v in r.items() if k != "password_hash"}
            if not item.get("email") and item.get("_id"):
                item["email"] = str(item["_id"]).lower()
            if owner and str(item.get("email", "")).lower() == owner:
                item["role"] = "admin"
            item["has_password"] = bool(r.get("password_hash"))
            sanitized.append(item)
        sanitized.sort(key=lambda r: str(r.get("created_at", "")), reverse=True)
        return sanitized

    async def set_user_status(self, raw_email: str, status: str) -> dict[str, Any]:
        email = normalize_email(raw_email)
        if not email:
            raise HTTPException(status_code=400, detail="Invalid email.")
        if email == get_owner_email():
            raise HTTPException(status_code=400, detail="Cannot disable the owner account.")
        new_status = "disabled" if status == "disabled" else "active"
        doc = await DB.get_doc("users", email)
        if not doc:
            raise HTTPException(status_code=404, detail="User not found.")
        updated = await DB.set_doc("users", email, {"status": new_status, "updated_at": utc_now_iso()}, merge=True)
        return {k: v for k, v in updated.items() if k != "password_hash"}

    async def delete_user(self, raw_email: str) -> None:
        email = normalize_email(raw_email)
        if not email:
            raise HTTPException(status_code=400, detail="Invalid email.")
        if email == get_owner_email():
            raise HTTPException(status_code=400, detail="Cannot delete the owner account.")
        await DB.delete_doc("users", email)


USER_MANAGER = UserInviteManager()


# --- Legacy GCS WhitelistStore (fallback for pre-invite whitelist entries) ---

class WhitelistStore:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._synced_contacts: dict[str, str] = {}
        self._manual_emails: set[str] = set()
        self._blocked_emails: set[str] = set()
        self._last_synced_utc: str | None = None
        self._last_loaded_mono: float | None = None

    def _to_payload_locked(self) -> dict[str, Any]:
        return {
            "synced_contacts": [{"email": e, "name": n} for e, n in sorted(self._synced_contacts.items())],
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
            if not force and self._last_loaded_mono is not None and (now - self._last_loaded_mono) < _WHITELIST_REFRESH_INTERVAL_S:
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
                headers={"Authorization": f"Bearer {token}", "Content-Type": "application/json"},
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
        now_iso = utc_now_iso()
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
            active_synced = {e: n for e, n in self._synced_contacts.items() if e not in self._blocked_emails}
            all_allowed = set(active_synced.keys()) | self._manual_emails
            if owner:
                all_allowed.add(owner)
            contacts_preview = [{"email": e, "name": active_synced[e]} for e in sorted(active_synced.keys())[:200]]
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


def parse_contacts_csv(csv_text: str) -> dict[str, str]:
    contacts: dict[str, str] = {}
    reader = csv.DictReader(io.StringIO(csv_text))
    if reader.fieldnames:
        for row in reader:
            name = ((row.get("Name") or "") or f"{row.get('First Name', '')} {row.get('Last Name', '')}".strip()).strip()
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
    bearer = _extract_bearer_token(request)
    cookie = request.cookies.get(SESSION_COOKIE_NAME)
    user = verify_session_token(bearer or cookie)
    if user is None:
        return None
    if not await USER_MANAGER.is_active_user(user.email):
        return None
    return user


async def require_user(request: Request) -> AuthUser | None:
    """FastAPI dependency protecting API endpoints (supports both Web cookie & Mobile Bearer JWT)."""
    if not is_auth_enabled():
        return None
    bearer = _extract_bearer_token(request)
    cookie = request.cookies.get(SESSION_COOKIE_NAME)
    user = verify_session_token(bearer or cookie)
    if user is None:
        raise HTTPException(status_code=401, detail="Sign in to use Simple Driving.")
    if not await USER_MANAGER.is_active_user(user.email):
        raise HTTPException(
            status_code=403,
            detail="Your account is not active on Simple Driving. Request an invite from the administrator.",
        )
    return user


async def require_owner(request: Request) -> AuthUser:
    """FastAPI dependency restricting admin KPIs, invites, and budget controls to the owner."""
    if not is_auth_enabled():
        # In local dev without auth configured, allow local admin testing
        return AuthUser(email="local-admin@localhost", name="Local Admin", picture="", is_owner=True)
    user = await require_user(request)
    if user is None or not user.is_owner:
        raise HTTPException(status_code=403, detail="Only the app administrator can access this endpoint.")
    return user
