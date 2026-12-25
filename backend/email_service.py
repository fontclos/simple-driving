from __future__ import annotations

import os
from typing import Any

import httpx

_EMAIL_CLIENT: httpx.AsyncClient | None = None


def _get_email_client() -> httpx.AsyncClient:
    global _EMAIL_CLIENT
    if _EMAIL_CLIENT is None or _EMAIL_CLIENT.is_closed:
        _EMAIL_CLIENT = httpx.AsyncClient(timeout=10.0)
    return _EMAIL_CLIENT


def get_email_provider() -> str:
    return os.environ.get("EMAIL_PROVIDER", "resend").strip().lower()


def get_email_api_key() -> str:
    return os.environ.get("EMAIL_API_KEY", "").strip()


def get_email_from() -> str:
    return os.environ.get("EMAIL_FROM", "Simple Driving <onboarding@resend.dev>").strip()


def is_email_configured() -> bool:
    return bool(get_email_api_key())


async def send_transactional_email(
    *,
    to_email: str,
    subject: str,
    html_body: str,
    text_body: str,
) -> dict[str, Any]:
    """
    Send transactional email via Resend or Brevo free tier.
    Fails gracefully when EMAIL_API_KEY is not configured yet so invites still return
    a copyable invite URL in the admin dashboard.
    """
    api_key = get_email_api_key()
    if not api_key:
        return {"sent": False, "provider": "none", "reason": "EMAIL_API_KEY not configured"}

    provider = get_email_provider()
    sender = get_email_from()
    client = _get_email_client()

    try:
        if provider == "brevo":
            # Parse "Display Name <email@domain>" if present
            sender_name = "Simple Driving"
            sender_addr = sender
            if "<" in sender and ">" in sender:
                sender_name = sender.split("<", 1)[0].strip().strip('"') or "Simple Driving"
                sender_addr = sender.split("<", 1)[1].split(">", 1)[0].strip()

            resp = await client.post(
                "https://api.brevo.com/v3/smtp/email",
                headers={"api-key": api_key, "Content-Type": "application/json"},
                json={
                    "sender": {"name": sender_name, "email": sender_addr},
                    "to": [{"email": to_email}],
                    "subject": subject,
                    "htmlContent": html_body,
                    "textContent": text_body,
                },
            )
            if 200 <= resp.status_code < 300:
                return {"sent": True, "provider": "brevo", "status": resp.status_code}
            return {"sent": False, "provider": "brevo", "reason": f"HTTP {resp.status_code}: {resp.text[:160]}"}

        # Default: Resend
        resp = await client.post(
            "https://api.resend.com/emails",
            headers={"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"},
            json={
                "from": sender,
                "to": [to_email],
                "subject": subject,
                "html": html_body,
                "text": text_body,
            },
        )
        if 200 <= resp.status_code < 300:
            return {"sent": True, "provider": "resend", "status": resp.status_code}
        return {"sent": False, "provider": "resend", "reason": f"HTTP {resp.status_code}: {resp.text[:160]}"}
    except Exception as exc:
        return {"sent": False, "provider": provider, "reason": str(exc)}


async def send_invite_email(
    *,
    to_email: str,
    invite_url: str,
    lang: str = "it",
) -> dict[str, Any]:
    if lang == "en":
        subject = "You're invited to Simple Driving (Android Beta)"
        text_body = (
            "You've been invited to try Simple Driving — the calm, symmetric round-trip navigator for Northern Italy.\n\n"
            f"Complete your registration (Google Sign-In or email + password) and download the Android app here:\n{invite_url}\n\n"
            "This invite link is valid for 7 days."
        )
        html_body = (
            "<div style='font-family:Roboto,Arial,sans-serif;max-width:520px;margin:0 auto;color:#202124'>"
            "<h2 style='color:#1a73e8'>Welcome to Simple Driving</h2>"
            "<p>You've been invited to the private beta of <strong>Simple Driving</strong> — calm, simplest-route navigation "
            "that plans your outbound and return trip together across Northern Italy.</p>"
            f"<p style='margin:24px 0'><a href='{invite_url}' style='background:#1a73e8;color:#fff;padding:12px 22px;"
            "border-radius:999px;text-decoration:none;font-weight:600;display:inline-block'>Accept Invite &amp; Register</a></p>"
            "<p style='font-size:13px;color:#5f6368'>Sign up with Google or create a password. Once registered, you'll unlock "
            "Google Play Internal Testing (for Android Auto) and the signed APK download. Valid for 7 days.</p>"
            "</div>"
        )
    else:
        subject = "Sei stato invitato a Simple Driving (Beta Android)"
        text_body = (
            "Sei stato invitato a provare Simple Driving — il navigatore semplice e simmetrico per il Nord Italia.\n\n"
            f"Completa la registrazione (con Google o email + password) e scarica l'app Android qui:\n{invite_url}\n\n"
            "Il link di invito è valido per 7 giorni."
        )
        html_body = (
            "<div style='font-family:Roboto,Arial,sans-serif;max-width:520px;margin:0 auto;color:#202124'>"
            "<h2 style='color:#1a73e8'>Benvenuto in Simple Driving</h2>"
            "<p>Sei stato invitato alla beta privata di <strong>Simple Driving</strong> — il navigatore che sceglie il percorso "
            "più semplice e pianifica andata e ritorno insieme in tutto il Nord Italia.</p>"
            f"<p style='margin:24px 0'><a href='{invite_url}' style='background:#1a73e8;color:#fff;padding:12px 22px;"
            "border-radius:999px;text-decoration:none;font-weight:600;display:inline-block'>Accetta invito e registrati</a></p>"
            "<p style='font-size:13px;color:#5f6368'>Puoi registrarti con Google oppure email e password. Dopo la registrazione "
            "potrai accedere a Google Play Internal Testing (per Android Auto) e al download dell'APK. Valido per 7 giorni.</p>"
            "</div>"
        )
    return await send_transactional_email(
        to_email=to_email,
        subject=subject,
        html_body=html_body,
        text_body=text_body,
    )


async def send_password_reset_email(
    *,
    to_email: str,
    reset_url: str,
    lang: str = "it",
) -> dict[str, Any]:
    if lang == "en":
        subject = "Reset your Simple Driving password"
        text_body = f"Reset your Simple Driving password using this link (valid for 1 hour):\n{reset_url}"
        html_body = (
            "<div style='font-family:Roboto,Arial,sans-serif;max-width:520px;margin:0 auto;color:#202124'>"
            "<h2 style='color:#1a73e8'>Reset your password</h2>"
            f"<p><a href='{reset_url}' style='background:#1a73e8;color:#fff;padding:11px 20px;border-radius:999px;"
            "text-decoration:none;font-weight:600;display:inline-block'>Choose New Password</a></p>"
            "<p style='font-size:13px;color:#5f6368'>This link expires in 1 hour. If you did not request this, you can safely ignore this email.</p>"
            "</div>"
        )
    else:
        subject = "Reimposta la password di Simple Driving"
        text_body = f"Reimposta la tua password di Simple Driving con questo link (valido 1 ora):\n{reset_url}"
        html_body = (
            "<div style='font-family:Roboto,Arial,sans-serif;max-width:520px;margin:0 auto;color:#202124'>"
            "<h2 style='color:#1a73e8'>Reimposta la password</h2>"
            f"<p><a href='{reset_url}' style='background:#1a73e8;color:#fff;padding:11px 20px;border-radius:999px;"
            "text-decoration:none;font-weight:600;display:inline-block'>Imposta nuova password</a></p>"
            "<p style='font-size:13px;color:#5f6368'>Il link scade tra 1 ora. Se non hai richiesto il reset, ignora questa email.</p>"
            "</div>"
        )
    return await send_transactional_email(
        to_email=to_email,
        subject=subject,
        html_body=html_body,
        text_body=text_body,
    )
