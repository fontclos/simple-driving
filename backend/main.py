from __future__ import annotations

import os
import urllib.parse
from pathlib import Path
from typing import Any

import httpx
from fastapi import Depends, FastAPI, HTTPException, Query, Request, Response
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, StreamingResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

from auth import (
    USER_MANAGER,
    WHITELIST,
    AuthUser,
    _get_gcp_metadata_token,
    clear_session_cookie,
    get_google_client_id,
    get_optional_user,
    get_owner_email,
    is_auth_enabled,
    parse_contacts_csv,
    require_owner,
    require_user,
    set_session_cookie,
    verify_google_id_token,
)
from db import DB, utc_now_iso
from email_service import is_email_configured, send_invite_email, send_password_reset_email
from geocoder import reverse_geocode, search_addresses
from models import RerouteRequest, RerouteResponse, RoundTripRequest, RoundTripResponse
from solver import (
    GRAPHHOPPER_URL,
    ROUTE_CACHE,
    GraphHopperError,
    RouteValidationError,
    solve_round_trip,
    solve_simple_reroute,
)
from telemetry import (
    build_admin_kpis,
    get_latest_release,
    get_runtime_settings,
    list_feedback,
    record_apk_download,
    record_client_event,
    record_route_kpi,
    resolve_feedback,
    submit_feedback,
    update_runtime_settings,
)
from traffic import TRAFFIC_CACHE, WEEKLY_BUDGET, is_traffic_enabled
from ztl import load_ztl_zones, parse_rome_time

ROOT_DIR = Path(__file__).resolve().parent.parent
WEB_DIR = ROOT_DIR / "web"

app = FastAPI(
    title="Simple Driving — Northern Italy Round-Trip & Navigation API",
    version="2.0.0",
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)


@app.middleware("http")
async def no_cache_ui_assets(request, call_next):
    response = await call_next(request)
    path = request.url.path
    if path in ("/", "/login", "/invite", "/reset-password", "/home", "/admin") or path.endswith((".html", ".css", ".js")):
        response.headers["Cache-Control"] = "no-cache, must-revalidate"
    return response


def _public_base_url(request: Request) -> str:
    env_url = os.environ.get("PUBLIC_BASE_URL", "").strip().rstrip("/")
    if env_url:
        return env_url
    proto = request.headers.get("x-forwarded-proto") or request.url.scheme or "https"
    host = request.headers.get("host") or request.url.netloc
    return f"{proto}://{host}".rstrip("/")


def _apk_bucket() -> str:
    return os.environ.get("APK_BUCKET", "").strip()


# --- Request Payloads ---

class GoogleLoginPayload(BaseModel):
    credential: str


class PasswordLoginPayload(BaseModel):
    email: str
    password: str


class MobileLoginPayload(BaseModel):
    credential: str | None = None
    email: str | None = None
    password: str | None = None


class MobileRefreshPayload(BaseModel):
    refresh_token: str


class RegisterPasswordPayload(BaseModel):
    token: str
    name: str = ""
    password: str


class RegisterGooglePayload(BaseModel):
    token: str
    credential: str


class ForgotPasswordPayload(BaseModel):
    email: str
    lang: str = "it"


class ResetPasswordPayload(BaseModel):
    token: str
    new_password: str


class AdminInvitePayload(BaseModel):
    email: str
    lang: str = "it"


class AdminUserStatusPayload(BaseModel):
    status: str  # "active" | "disabled"


class AdminSettingsPayload(BaseModel):
    traffic_paused: bool | None = None
    weekly_traffic_cap: int | None = None
    play_internal_url: str | None = None


class TelemetryEventPayload(BaseModel):
    event_type: str  # choice_simplest | choice_fastest | return_trip_started | off_route_reroute
    app_version: str | None = None
    corridor_label: str | None = None


class FeedbackSubmitPayload(BaseModel):
    category: str = "route_issue"  # route_issue | ztl_error | crash | other
    message: str
    app_version: str = ""
    corridor_label: str = ""


class FeedbackStatusPayload(BaseModel):
    status: str = "resolved"


class ReleaseRegisterPayload(BaseModel):
    version_code: int
    version_name: str
    gcs_object: str
    sha256: str = ""
    changelog_en: str = ""
    changelog_it: str = ""
    play_internal_url: str = ""
    is_latest: bool = True


class EmailPayload(BaseModel):
    email: str


class CsvImportPayload(BaseModel):
    csv_text: str


# Curated Northern Italy benchmark presets (Piemonte + cross-region Northern Italy)
PIEMONTE_PRESETS = [
    {
        "id": "torino_alba",
        "name": "Torino → Alba (Langhe)",
        "description": "Classic city-to-hills trip: Tangenziale/A6 vs. calm SS/SP roads",
        "origin": {"lat": 45.0703, "lon": 7.6869, "label": "Torino (Piazza Castello)"},
        "destination": {"lat": 44.7009, "lon": 8.0357, "label": "Alba (Centro)"},
    },
    {
        "id": "torino_ivrea",
        "name": "Torino → Ivrea (Canavese)",
        "description": "A5 motorway vs. straight provincial corridor north of Torino",
        "origin": {"lat": 45.0703, "lon": 7.6869, "label": "Torino (Centro)"},
        "destination": {"lat": 45.4668, "lon": 7.8761, "label": "Ivrea"},
    },
    {
        "id": "torino_asti",
        "name": "Torino → Asti",
        "description": "A21 autostrada vs. SS10 Padana Inferiore across the hills",
        "origin": {"lat": 45.0631, "lon": 7.6788, "label": "Torino Porta Nuova"},
        "destination": {"lat": 44.9008, "lon": 8.2064, "label": "Asti"},
    },
    {
        "id": "torino_chieri",
        "name": "Torino → Chieri (Urban + Collina)",
        "description": "Short trip with one-way city streets & hill roads — great symmetry test",
        "origin": {"lat": 45.0703, "lon": 7.6869, "label": "Torino (Piazza Castello)"},
        "destination": {"lat": 45.0124, "lon": 7.8226, "label": "Chieri"},
    },
    {
        "id": "cuneo_saluzzo",
        "name": "Cuneo → Saluzzo",
        "description": "Flat Piemonte plain roads with roundabouts & provincial junctions",
        "origin": {"lat": 44.3845, "lon": 7.5427, "label": "Cuneo"},
        "destination": {"lat": 44.6457, "lon": 7.4931, "label": "Saluzzo"},
    },
    {
        "id": "milano_bergamo",
        "name": "Milano → Bergamo",
        "description": "Northern Italy corridor: A4 motorway vs. simpler SS/SP state roads",
        "origin": {"lat": 45.4859, "lon": 9.2043, "label": "Milano Centrale"},
        "destination": {"lat": 45.6942, "lon": 9.6707, "label": "Bergamo"},
    },
    {
        "id": "verona_padova",
        "name": "Verona → Padova",
        "description": "Veneto east-west drive: A4 vs. straight SR11 Padana Superiore",
        "origin": {"lat": 45.4292, "lon": 10.9825, "label": "Verona Porta Nuova"},
        "destination": {"lat": 45.4175, "lon": 11.8806, "label": "Padova"},
    },
]


# --- Authentication, Invite Registration & Mobile Token Endpoints ---

@app.get("/api/auth/config")
async def auth_config() -> dict[str, Any]:
    return {
        "auth_required": is_auth_enabled(),
        "client_id": get_google_client_id() if is_auth_enabled() else None,
        "password_auth_enabled": True,
        "email_configured": is_email_configured(),
    }


@app.get("/api/auth/me")
async def auth_me(request: Request) -> dict[str, Any]:
    if not is_auth_enabled():
        return {"auth_required": False, "authenticated": True, "is_owner": True, "role": "admin"}
    user = await get_optional_user(request)
    if user is None:
        return {"auth_required": True, "authenticated": False}
    return {
        "auth_required": True,
        "authenticated": True,
        "email": user.email,
        "name": user.name,
        "picture": user.picture,
        "is_owner": user.is_owner,
        "role": "admin" if user.is_owner else "user",
    }


@app.post("/api/auth/google")
async def auth_google_login(
    payload: GoogleLoginPayload,
    request: Request,
    response: Response,
) -> dict[str, Any]:
    info = await verify_google_id_token(payload.credential)
    email = info["email"]
    if not await USER_MANAGER.is_active_user(email):
        raise HTTPException(
            status_code=403,
            detail="This account has not been invited to Simple Driving yet. Ask the administrator for an invite link.",
        )

    await USER_MANAGER.ensure_owner_record()
    await DB.set_doc(
        "users",
        email,
        {
            "email": email,
            "name": info["name"],
            "picture": info["picture"],
            "role": "admin" if email == get_owner_email() else "user",
            "status": "active",
            "last_seen_at": utc_now_iso(),
        },
        merge=True,
    )
    user = AuthUser(
        email=email,
        name=info["name"],
        picture=info["picture"],
        is_owner=(email == get_owner_email()),
    )
    set_session_cookie(response, request, user)
    return {
        "authenticated": True,
        "email": user.email,
        "name": user.name,
        "picture": user.picture,
        "is_owner": user.is_owner,
    }


@app.post("/api/auth/login")
async def auth_password_login(
    payload: PasswordLoginPayload,
    request: Request,
    response: Response,
) -> dict[str, Any]:
    user = await USER_MANAGER.authenticate_password(payload.email, payload.password)
    set_session_cookie(response, request, user)
    return {
        "authenticated": True,
        "email": user.email,
        "name": user.name,
        "picture": user.picture,
        "is_owner": user.is_owner,
    }


@app.get("/api/auth/invite/{token}")
async def auth_check_invite(token: str) -> dict[str, Any]:
    inv = await USER_MANAGER.verify_invite_token(token)
    return {
        "valid": True,
        "email": inv["email"],
        "lang": inv.get("lang", "it"),
        "expires_at": inv.get("expires_at"),
        "google_sso_enabled": bool(get_google_client_id()),
    }


@app.post("/api/auth/register/password")
async def auth_register_password(
    payload: RegisterPasswordPayload,
    request: Request,
    response: Response,
) -> dict[str, Any]:
    user = await USER_MANAGER.redeem_invite_with_password(
        payload.token,
        name=payload.name,
        password=payload.password,
    )
    set_session_cookie(response, request, user)
    return {
        "authenticated": True,
        "email": user.email,
        "name": user.name,
        "is_owner": user.is_owner,
    }


@app.post("/api/auth/register/google")
async def auth_register_google(
    payload: RegisterGooglePayload,
    request: Request,
    response: Response,
) -> dict[str, Any]:
    google_info = await verify_google_id_token(payload.credential)
    user = await USER_MANAGER.redeem_invite_with_google(payload.token, google_info)
    set_session_cookie(response, request, user)
    return {
        "authenticated": True,
        "email": user.email,
        "name": user.name,
        "picture": user.picture,
        "is_owner": user.is_owner,
    }


@app.post("/api/auth/forgot-password")
async def auth_forgot_password(payload: ForgotPasswordPayload, request: Request) -> dict[str, Any]:
    raw_token, email = await USER_MANAGER.create_password_reset(payload.email)
    if raw_token and email:
        reset_url = f"{_public_base_url(request)}/reset-password?token={urllib.parse.quote(raw_token)}"
        await send_password_reset_email(to_email=email, reset_url=reset_url, lang=payload.lang)
    # Always return generic OK to avoid email enumeration
    return {"ok": True}


@app.post("/api/auth/reset-password")
async def auth_reset_password(payload: ResetPasswordPayload) -> dict[str, Any]:
    email = await USER_MANAGER.complete_password_reset(payload.token, payload.new_password)
    return {"ok": True, "email": email}


@app.post("/api/auth/mobile/login")
async def auth_mobile_login(payload: MobileLoginPayload) -> dict[str, Any]:
    """Android app login supporting either Google ID token or email + password."""
    if payload.credential:
        info = await verify_google_id_token(payload.credential)
        email = info["email"]
        if not await USER_MANAGER.is_active_user(email):
            raise HTTPException(status_code=403, detail="Account not invited to Simple Driving.")
        user = AuthUser(
            email=email,
            name=info["name"],
            picture=info["picture"],
            is_owner=(email == get_owner_email()),
        )
    elif payload.email and payload.password:
        user = await USER_MANAGER.authenticate_password(payload.email, payload.password)
    else:
        raise HTTPException(status_code=400, detail="Provide either Google credential or email and password.")

    tokens = await USER_MANAGER.issue_mobile_tokens(user)
    return {
        **tokens,
        "user": {
            "email": user.email,
            "name": user.name,
            "picture": user.picture,
            "is_owner": user.is_owner,
        },
    }


@app.post("/api/auth/mobile/refresh")
async def auth_mobile_refresh(payload: MobileRefreshPayload) -> dict[str, Any]:
    user, tokens = await USER_MANAGER.rotate_refresh_token(payload.refresh_token)
    return {
        **tokens,
        "user": {
            "email": user.email,
            "name": user.name,
            "picture": user.picture,
            "is_owner": user.is_owner,
        },
    }


@app.post("/api/auth/mobile/logout")
async def auth_mobile_logout(payload: MobileRefreshPayload) -> dict[str, Any]:
    await USER_MANAGER.revoke_refresh_token(payload.refresh_token)
    return {"ok": True}


@app.post("/api/auth/logout")
async def auth_logout(response: Response) -> dict[str, Any]:
    clear_session_cookie(response)
    return {"authenticated": False}


# --- Legacy Whitelist Compatibility Endpoints (preserved for existing admin scripts/tests) ---

@app.get("/api/admin/whitelist")
async def admin_get_whitelist(_owner: AuthUser = Depends(require_owner)) -> dict[str, Any]:
    await WHITELIST.ensure_loaded(force=True)
    return WHITELIST.summary()


@app.post("/api/admin/whitelist/add")
async def admin_add_email(payload: EmailPayload, _owner: AuthUser = Depends(require_owner)) -> dict[str, Any]:
    await WHITELIST.ensure_loaded()
    WHITELIST.add_manual_email(payload.email)
    await WHITELIST.save()
    return WHITELIST.summary()


@app.post("/api/admin/whitelist/remove")
async def admin_remove_email(payload: EmailPayload, _owner: AuthUser = Depends(require_owner)) -> dict[str, Any]:
    await WHITELIST.ensure_loaded()
    WHITELIST.remove_email(payload.email)
    await WHITELIST.save()
    return WHITELIST.summary()


@app.post("/api/admin/whitelist/import-csv")
async def admin_import_csv(payload: CsvImportPayload, _owner: AuthUser = Depends(require_owner)) -> dict[str, Any]:
    await WHITELIST.ensure_loaded()
    contacts = parse_contacts_csv(payload.csv_text)
    if not contacts:
        raise HTTPException(status_code=400, detail="No valid email addresses found in the uploaded CSV.")
    summary = WHITELIST.replace_synced_contacts(contacts)
    await WHITELIST.save()
    return summary


# --- Admin Portal v2 Endpoints (Invites, Users, KPIs, Budget Controls, Feedback, Releases) ---

@app.get("/api/admin/kpis")
async def admin_get_kpis(
    days: int = Query(30, ge=1, le=90),
    _owner: AuthUser = Depends(require_owner),
) -> dict[str, Any]:
    return await build_admin_kpis(
        days=days,
        traffic_budget_snapshot=WEEKLY_BUDGET.snapshot(),
        route_cache_stats=ROUTE_CACHE.stats(),
        traffic_cache_stats=TRAFFIC_CACHE.stats(),
    )


@app.get("/api/admin/invites")
async def admin_list_invites(_owner: AuthUser = Depends(require_owner)) -> list[dict[str, Any]]:
    return await USER_MANAGER.list_invites()


@app.post("/api/admin/invites")
async def admin_create_invite(
    payload: AdminInvitePayload,
    request: Request,
    owner: AuthUser = Depends(require_owner),
) -> dict[str, Any]:
    raw_token, inv = await USER_MANAGER.create_invite(
        payload.email,
        invited_by=owner.email,
        lang=payload.lang,
    )
    invite_url = f"{_public_base_url(request)}/invite?token={urllib.parse.quote(raw_token)}"
    email_result = await send_invite_email(
        to_email=inv["email"],
        invite_url=invite_url,
        lang=inv.get("lang", "it"),
    )
    return {
        "invite": inv,
        "invite_url": invite_url,
        "email_delivery": email_result,
    }


@app.post("/api/admin/invites/{token_hash}/resend")
async def admin_resend_invite(
    token_hash: str,
    request: Request,
    owner: AuthUser = Depends(require_owner),
) -> dict[str, Any]:
    existing = await DB.get_doc("invites", token_hash)
    if not existing:
        raise HTTPException(status_code=404, detail="Invite not found.")
    raw_token, inv = await USER_MANAGER.create_invite(
        existing["email"],
        invited_by=owner.email,
        lang=str(existing.get("lang", "it")),
    )
    invite_url = f"{_public_base_url(request)}/invite?token={urllib.parse.quote(raw_token)}"
    email_result = await send_invite_email(
        to_email=inv["email"],
        invite_url=invite_url,
        lang=inv.get("lang", "it"),
    )
    return {"invite": inv, "invite_url": invite_url, "email_delivery": email_result}


@app.delete("/api/admin/invites/{token_hash}")
async def admin_revoke_invite(token_hash: str, _owner: AuthUser = Depends(require_owner)) -> dict[str, Any]:
    await USER_MANAGER.revoke_invite(token_hash)
    return {"ok": True}


@app.get("/api/admin/users")
async def admin_list_users(_owner: AuthUser = Depends(require_owner)) -> list[dict[str, Any]]:
    return await USER_MANAGER.list_users()


@app.patch("/api/admin/users/{email}")
async def admin_update_user(
    email: str,
    payload: AdminUserStatusPayload,
    _owner: AuthUser = Depends(require_owner),
) -> dict[str, Any]:
    return await USER_MANAGER.set_user_status(email, payload.status)


@app.delete("/api/admin/users/{email}")
async def admin_delete_user(email: str, _owner: AuthUser = Depends(require_owner)) -> dict[str, Any]:
    await USER_MANAGER.delete_user(email)
    return {"ok": True}


@app.get("/api/admin/settings")
async def admin_get_settings(_owner: AuthUser = Depends(require_owner)) -> dict[str, Any]:
    settings = await get_runtime_settings(force_refresh=True)
    return {
        **settings,
        "weekly_traffic_budget": WEEKLY_BUDGET.snapshot(),
    }


@app.patch("/api/admin/settings")
async def admin_patch_settings(
    payload: AdminSettingsPayload,
    _owner: AuthUser = Depends(require_owner),
) -> dict[str, Any]:
    updated = await update_runtime_settings(
        traffic_paused=payload.traffic_paused,
        weekly_traffic_cap=payload.weekly_traffic_cap,
        play_internal_url=payload.play_internal_url,
    )
    if payload.weekly_traffic_cap is not None:
        WEEKLY_BUDGET.cap = updated["weekly_traffic_cap"]
    return {
        **updated,
        "weekly_traffic_budget": WEEKLY_BUDGET.snapshot(),
    }


@app.get("/api/admin/feedback")
async def admin_get_feedback(
    status: str | None = Query(None),
    _owner: AuthUser = Depends(require_owner),
) -> list[dict[str, Any]]:
    return await list_feedback(status_filter=status)


@app.patch("/api/admin/feedback/{feedback_id}")
async def admin_patch_feedback(
    feedback_id: str,
    payload: FeedbackStatusPayload,
    _owner: AuthUser = Depends(require_owner),
) -> dict[str, Any]:
    res = await resolve_feedback(feedback_id, status=payload.status)
    if res is None:
        raise HTTPException(status_code=404, detail="Feedback item not found.")
    return res


@app.post("/api/admin/releases")
async def admin_register_release(
    payload: ReleaseRegisterPayload,
    _owner: AuthUser = Depends(require_owner),
) -> dict[str, Any]:
    if payload.is_latest:
        existing = await DB.list_docs("releases", page_size=50)
        for rel in existing:
            if rel.get("is_latest") and str(rel.get("_id")) != str(payload.version_code):
                await DB.set_doc("releases", str(rel["_id"]), {"is_latest": False}, merge=True)
    doc = {
        "version_code": payload.version_code,
        "version_name": payload.version_name.strip(),
        "gcs_object": payload.gcs_object.strip(),
        "sha256": payload.sha256.strip(),
        "changelog_en": payload.changelog_en.strip(),
        "changelog_it": payload.changelog_it.strip(),
        "play_internal_url": payload.play_internal_url.strip(),
        "is_latest": payload.is_latest,
        "download_count": 0,
        "published_at": utc_now_iso(),
    }
    await DB.set_doc("releases", str(payload.version_code), doc)
    return doc


# --- Authenticated APK Release Check, Download, Telemetry & Feedback ---

@app.get("/api/app/latest")
async def app_latest_release(_user: AuthUser | None = Depends(require_user)) -> dict[str, Any]:
    rel = await get_latest_release()
    settings = await get_runtime_settings()
    play_url = (rel.get("play_internal_url") if rel else "") or settings.get("play_internal_url", "")
    if not rel:
        return {
            "available": False,
            "play_internal_url": play_url,
            "message": "Android APK v1.0 is currently in preparation.",
        }
    vc = int(rel["version_code"])
    return {
        "available": True,
        "version_code": vc,
        "version_name": rel.get("version_name", ""),
        "sha256": rel.get("sha256", ""),
        "changelog_en": rel.get("changelog_en", ""),
        "changelog_it": rel.get("changelog_it", ""),
        "published_at": rel.get("published_at", ""),
        "play_internal_url": play_url,
        "apk_download_path": f"/api/app/download/{vc}",
    }


@app.get("/api/app/download/{version_code}")
async def app_download_apk(
    version_code: int,
    _user: AuthUser | None = Depends(require_user),
) -> StreamingResponse:
    rel = await DB.get_doc("releases", str(version_code))
    if not rel or not rel.get("gcs_object"):
        raise HTTPException(status_code=404, detail="Requested APK version not found.")
    bucket = _apk_bucket()
    if not bucket:
        raise HTTPException(status_code=503, detail="Private APK storage bucket is not configured.")

    obj_name = urllib.parse.quote(str(rel["gcs_object"]), safe="")
    gcs_url = f"https://storage.googleapis.com/storage/v1/b/{bucket}/o/{obj_name}?alt=media"
    filename = f"simple-driving-v{rel.get('version_name', version_code)}.apk"

    async def _stream_apk():
        async with httpx.AsyncClient(timeout=60.0) as client:
            token = await _get_gcp_metadata_token(client)
            if not token:
                raise HTTPException(status_code=502, detail="Could not authenticate with private APK storage.")
            async with client.stream("GET", gcs_url, headers={"Authorization": f"Bearer {token}"}) as r:
                if r.status_code != 200:
                    raise HTTPException(status_code=404, detail="APK artifact missing in storage.")
                async for chunk in r.aiter_bytes(chunk_size=65536):
                    yield chunk

    await record_apk_download(version_code)
    return StreamingResponse(
        _stream_apk(),
        media_type="application/vnd.android.package-archive",
        headers={"Content-Disposition": f'attachment; filename="{filename}"'},
    )


@app.post("/api/telemetry/event")
async def telemetry_event(
    payload: TelemetryEventPayload,
    user: AuthUser | None = Depends(require_user),
) -> dict[str, Any]:
    await record_client_event(
        user_email=user.email if user else None,
        event_type=payload.event_type,
        app_version=payload.app_version,
        corridor_label=payload.corridor_label,
    )
    return {"ok": True}


@app.post("/api/feedback")
async def post_feedback(
    payload: FeedbackSubmitPayload,
    user: AuthUser | None = Depends(require_user),
) -> dict[str, Any]:
    if not payload.message or len(payload.message.strip()) < 3:
        raise HTTPException(status_code=400, detail="Please enter a short description of the issue.")
    return await submit_feedback(
        user_email=user.email if user else "anonymous@local",
        category=payload.category,
        message=payload.message,
        app_version=payload.app_version,
        corridor_label=payload.corridor_label,
    )


# --- Core Health, ZTL & Protected Routing / Geocoding Endpoints ---

@app.get("/api/health")
async def health(request: Request) -> dict[str, Any]:
    traffic_status = "enabled" if is_traffic_enabled() else "disabled"
    auth_on = is_auth_enabled()
    user = await get_optional_user(request) if auth_on else None
    show_details = (not auth_on) or (user is not None)
    try:
        async with httpx.AsyncClient(timeout=4.0) as client:
            r = await client.get(f"{GRAPHHOPPER_URL}/info")
            if r.status_code == 200:
                info = r.json()
                base: dict[str, Any] = {
                    "status": "ok",
                    "graphhopper": "ready",
                    "coverage": "northern_italy",
                    "auth_required": auth_on,
                    "live_traffic": traffic_status,
                    "version": info.get("version"),
                }
                if show_details:
                    base["weekly_traffic_budget"] = WEEKLY_BUDGET.snapshot()
                    base["ztl_zone_count"] = len(load_ztl_zones())
                    base["storage_mode"] = "memory" if DB.is_memory_mode else "firestore"
                    base["cache"] = {
                        "routes": ROUTE_CACHE.stats(),
                        "traffic": TRAFFIC_CACHE.stats(),
                    }
                    base["bbox"] = info.get("bbox")
                    base["profiles"] = [p.get("name") for p in info.get("profiles", [])]
                return base
    except Exception as exc:
        return {
            "status": "degraded",
            "graphhopper": "unavailable",
            "auth_required": auth_on,
            "live_traffic": traffic_status,
            "error": str(exc),
        }
    return {
        "status": "degraded",
        "graphhopper": "not_ready",
        "auth_required": auth_on,
        "live_traffic": traffic_status,
    }


@app.get("/api/presets")
async def presets(_user: AuthUser | None = Depends(require_user)) -> list[dict[str, Any]]:
    return PIEMONTE_PRESETS


@app.get("/api/ztl/zones")
async def get_ztl_zones(
    at_time: str | None = Query(None, description="Optional ISO-8601 timestamp to check active status"),
    locale: str = Query("en", pattern="^(en|it)$"),
    _user: AuthUser | None = Depends(require_user),
) -> dict[str, Any]:
    dt_rome = parse_rome_time(at_time)
    zones = load_ztl_zones()
    items = []
    for z in zones:
        items.append(
            {
                "id": z.id,
                "city": z.city,
                "name": z.name,
                "active": z.is_active_at(dt_rome, buffer_minutes=15),
                "description": z.description_it if locale == "it" else z.description_en,
                "polygon": z.coords,
            }
        )
    return {
        "evaluated_at_rome": dt_rome.isoformat(),
        "count": len(items),
        "zones": items,
    }


@app.post("/api/roundtrip", response_model=RoundTripResponse)
async def plan_round_trip(
    req: RoundTripRequest,
    request: Request,
    user: AuthUser | None = Depends(require_user),
) -> RoundTripResponse:
    app_ver = request.headers.get("x-app-version")
    try:
        resp = await solve_round_trip(req)
        await record_route_kpi(
            user_email=user.email if user else None,
            app_version=app_ver,
            cached=resp.cached,
            compute_time_ms=resp.compute_time_ms,
            symmetry_score=resp.recommended.symmetry.symmetry_score,
            ztl_blocked_count=len(resp.ztl_blocked_zones),
            ztl_warning_count=len(resp.ztl_warnings),
            traffic_status=resp.traffic_status,
        )
        return resp
    except RouteValidationError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
    except GraphHopperError as exc:
        await record_route_kpi(
            user_email=user.email if user else None,
            app_version=app_ver,
            cached=False,
            compute_time_ms=0,
            symmetry_score=0.0,
            ztl_blocked_count=0,
            ztl_warning_count=0,
            traffic_status="unavailable",
            error=True,
        )
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(status_code=500, detail=f"Solver error: {exc}") from exc


@app.get("/api/roundtrip", response_model=RoundTripResponse)
async def plan_round_trip_get(
    request: Request,
    origin_lat: float = Query(..., ge=-90.0, le=90.0),
    origin_lon: float = Query(..., ge=-180.0, le=180.0),
    dest_lat: float = Query(..., ge=-90.0, le=90.0),
    dest_lon: float = Query(..., ge=-180.0, le=180.0),
    avoid_highways: float = Query(0.8, ge=0.0, le=1.0),
    avoid_backroads: float = Query(0.75, ge=0.0, le=1.0),
    avoid_turns: float = Query(0.7, ge=0.0, le=1.0),
    avoid_left_turns: float = Query(0.8, ge=0.0, le=1.0),
    avoid_roundabouts: float = Query(0.6, ge=0.0, le=1.0),
    avoid_narrow_and_hairpins: float = Query(0.8, ge=0.0, le=1.0),
    avoid_unpaved_and_ferries: float = Query(0.85, ge=0.0, le=1.0),
    avoid_ztl: bool = Query(True),
    symmetry_strength: float = Query(0.85, ge=0.0, le=1.0),
    max_detour_pct: float = Query(35.0, ge=5.0, le=150.0),
    corridor_radius_m: float = Query(80.0, ge=30.0, le=250.0),
    include_return: bool = Query(True),
    include_alternatives: bool = Query(True),
    include_traffic: bool = Query(True),
    departure_time: str | None = Query(None),
    return_time: str | None = Query(None),
    locale: str = Query("en", pattern="^(en|it)$"),
    user: AuthUser | None = Depends(require_user),
) -> RoundTripResponse:
    from models import LatLon, RoutePreferences

    req = RoundTripRequest(
        origin=LatLon(lat=origin_lat, lon=origin_lon),
        destination=LatLon(lat=dest_lat, lon=dest_lon),
        preferences=RoutePreferences(
            avoid_highways=avoid_highways,
            avoid_backroads=avoid_backroads,
            avoid_turns=avoid_turns,
            avoid_left_turns=avoid_left_turns,
            avoid_roundabouts=avoid_roundabouts,
            avoid_narrow_and_hairpins=avoid_narrow_and_hairpins,
            avoid_unpaved_and_ferries=avoid_unpaved_and_ferries,
            avoid_ztl=avoid_ztl,
            symmetry_strength=symmetry_strength,
            max_detour_pct=max_detour_pct,
            corridor_radius_m=corridor_radius_m,
        ),
        include_return=include_return,
        include_alternatives=include_alternatives,
        include_traffic=include_traffic,
        departure_time=departure_time,
        return_time=return_time,
        locale=locale,
    )
    return await plan_round_trip(req, request, user)


@app.post("/api/reroute", response_model=RerouteResponse)
async def reroute_simple_corridor(
    req: RerouteRequest,
    request: Request,
    user: AuthUser | None = Depends(require_user),
) -> RerouteResponse:
    try:
        res = await solve_simple_reroute(req)
        await record_client_event(
            user_email=user.email if user else None,
            event_type="off_route_reroute",
            app_version=request.headers.get("x-app-version"),
        )
        return res
    except RouteValidationError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
    except GraphHopperError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc
    except Exception as exc:
        raise HTTPException(status_code=500, detail=f"Reroute error: {exc}") from exc


@app.get("/api/geocode")
async def geocode(
    q: str = Query(..., min_length=2, max_length=120),
    lat: float | None = Query(None, ge=-90.0, le=90.0),
    lon: float | None = Query(None, ge=-180.0, le=180.0),
    _user: AuthUser | None = Depends(require_user),
) -> list[dict[str, Any]]:
    """Type-ahead Italian address search (Photon-first with Nominatim fallback)."""
    try:
        _, results = await search_addresses(q, lat=lat, lon=lon, limit=6)
        return results
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Geocoding error: {exc}") from exc


@app.get("/api/reverse")
async def reverse(
    lat: float = Query(..., ge=-90.0, le=90.0),
    lon: float = Query(..., ge=-180.0, le=180.0),
    _user: AuthUser | None = Depends(require_user),
) -> dict[str, Any]:
    """Reverse geocode map tap / marker drag into a concise Italian street & town label."""
    try:
        return await reverse_geocode(lat, lon)
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Reverse geocoding error: {exc}") from exc


# Serve bilingual Simple Driving Web Portal (Landing, Invite Registration, Download Hub & Admin KPIs)
if WEB_DIR.exists():
    @app.api_route("/privacy", methods=["GET", "HEAD"], include_in_schema=False)
    async def serve_privacy_policy() -> FileResponse:
        return FileResponse(WEB_DIR / "privacy.html")

    @app.get("/login", include_in_schema=False)
    @app.get("/invite", include_in_schema=False)
    @app.get("/reset-password", include_in_schema=False)
    @app.get("/home", include_in_schema=False)
    @app.get("/admin", include_in_schema=False)
    async def serve_portal_spa() -> FileResponse:
        return FileResponse(WEB_DIR / "index.html")

    app.mount("/", StaticFiles(directory=str(WEB_DIR), html=True), name="web")


if __name__ == "__main__":
    import uvicorn

    port = int(os.environ.get("PORT", "8000"))
    uvicorn.run("main:app", host="0.0.0.0", port=port, reload=False)
