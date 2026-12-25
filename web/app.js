(() => {
  "use strict";

  const $ = (id) => document.getElementById(id);

  const I18N = {
    en: {
      nav_portal: "App & Download",
      nav_admin: "Admin KPIs",
      nav_signin: "Sign in",
      nav_signout: "Sign out",
      hero_eyebrow: "Android & Android Auto · Northern Italy",
      hero_title: "Drive the simplest route. Take the same road home.",
      hero_subtitle:
        "Simple Driving skips stressful multi-lane merges, tricky left turns, narrow backroads, and active Italian ZTLs — planning your outbound and return trips together so the drive back always feels familiar.",
      hero_cta_primary: "Private Beta — Sign in",
      hero_cta_secondary: "Explore features",
      hero_footnote:
        "Access is currently by personal invite. Have an invite email? Open the link inside to register and download the Android app.",
      showcase_route: "Torino ↔ Alba · Simplest Symmetric",
      showcase_metric: "98% same road back · 0 ZTLs",
      features_heading: "Built for calm, predictable everyday driving",
      features_sub:
        "Designed from the ground up for Northern Italy's roads, roundabouts, tunnels, and historic city centers.",
      f1_title: "Simplest, not just fastest",
      f1_desc:
        "Minimizes stressful merges, left turns across traffic, narrow 1-lane shortcuts, and steep hairpins while keeping travel times truthful with live traffic.",
      f2_title: "Same familiar road back",
      f2_desc:
        "Plans outbound A→B and return B→A together as a matched pair. Hours after parking, tap one button to drive home on the exact road you already know.",
      f3_title: "Time-aware Italian ZTLs",
      f3_desc:
        "Checks weekday, evening, holiday, and patron-saint ZTL schedules across Northern Italy for both departure and return times, warning you if your destination is inside an active zone.",
      f4_title: "Native Android Auto & 3D HUD",
      f4_desc:
        "Full turn-by-turn guidance on your car's head unit and instrument cluster, with roundabout exit numbers, speed limits, autovelox alerts, and calm Italian/English voice prompts.",
      f5_title: "Tunnel & valley resilience",
      f5_desc:
        "Automatically caches your active A↔B corridor map tiles on your phone before you roll out, with smooth tunnel dead-reckoning and automatic dark night mode.",
      f6_title: "Privacy-first by design",
      f6_desc:
        "Zero ad tracking, zero raw GPS history stored on servers, and no home addresses uploaded. Saved places stay strictly on your Android device.",
      login_title: "Sign in to Simple Driving",
      login_desc:
        "Sign in with your invited account to access Google Play Internal Testing and download the Android APK.",
      or_email: "or sign in with email",
      login_btn: "Sign in",
      forgot_pw: "Forgot password?",
      back_home: "Back to overview",
      invite_title: "Complete your registration",
      invite_checking: "Validating your invite link…",
      or_set_password: "or register with a password",
      label_name: "Your name",
      label_choose_pw: "Choose a password (min 8 chars)",
      invite_btn: "Create account & continue",
      reset_title: "Reset password",
      reset_desc_req: "Enter your account email and we'll send a 1-hour password reset link.",
      send_reset_btn: "Send reset link",
      label_new_pw: "New password (min 8 chars)",
      save_new_pw_btn: "Save new password",
      back_login: "Back to Sign in",
      portal_sub: "Install the Android app for Northern Italy, Android Auto, and live calm routing.",
      open_admin: "Open Admin KPIs",
      dl_heading: "Get Simple Driving for Android",
      dl_desc:
        "Google Play Internal Testing is recommended for automatic updates and seamless Android Auto approval on your car head unit. A signed direct APK backup is also available below.",
      play_cta: "Join Google Play Internal Testing",
      apk_cta: "Download Signed APK",
      release_pending: "APK v1.0.0 is being finalized — check back shortly",
      meta_version: "Version:",
      meta_notes: "Release notes:",
      meta_sha: "APK SHA-256:",
      setup_heading: "Quick Start & Android Auto Guide",
      step_1:
        "<strong>Sign in on your phone:</strong> Open Simple Driving and log in with Google or your invited email &amp; password.",
      step_2:
        "<strong>Plan A ↔ B together:</strong> Pick your destination and calmness preset (Calm / Balanced / Fast+Sym). Active Northern Italy ZTLs are avoided automatically for both legs.",
      step_3:
        "<strong>Connect to Android Auto:</strong> Plug into your car (or connect wirelessly) — Simple Driving appears right in your car's Navigation apps with live turn cards and cluster guidance.",
      step_4:
        "<strong>Drive home on the same road:</strong> Hours after parking, tap <strong>Start Return Trip</strong> on your phone or car screen.",
      fb_heading: "Report a Route or ZTL Issue",
      fb_desc:
        "Spotted a changed ZTL schedule, narrow road, or routing glitch in Northern Italy? Send it straight to the admin queue.",
      fb_cat: "Category",
      fb_opt_route: "Route / Simplicity",
      fb_opt_crash: "App / Android Auto bug",
      fb_opt_other: "Other",
      fb_corridor: "Corridor (optional)",
      fb_msg: "Details",
      fb_send: "Send report",
      admin_title: "Admin KPIs & Operations",
      refresh_btn: "Refresh",
      kpi_users: "Users & Activity",
      kpi_routes: "Routes & Latency",
      kpi_quality: "Simple Driving Quality",
      kpi_downloads: "APK Downloads & Issues",
      budget_title: "Weekly Live-Traffic Budget",
      save_btn: "Save",
      save_play_btn: "Save Play URL",
      trend_title: "Daily Activity & Version Adoption",
      invites_title: "Invite Beta Users",
      invites_desc: "Add an email to send an invite link for SSO or password registration.",
      send_invite_btn: "Send invite",
      users_title: "Registered Users",
      users_desc: "Manage active accounts, app versions, and per-user route counts.",
      queue_title: "User Feedback & Route Issues Queue",
      queue_desc: "Reports submitted from Android and the web portal.",
      footer_privacy: "Privacy-first telemetry · Zero raw GPS tracks stored on server",
    },
    it: {
      nav_portal: "App e Download",
      nav_admin: "KPI Admin",
      nav_signin: "Accedi",
      nav_signout: "Esci",
      hero_eyebrow: "Android e Android Auto · Nord Italia",
      hero_title: "Scegli la strada più semplice. Torna dalla stessa via.",
      hero_subtitle:
        "Simple Driving evita immissioni stressanti, svolte a sinistra difficili, stradine strette e ZTL attive — pianificando andata e ritorno insieme così il rientro è sempre familiare.",
      hero_cta_primary: "Beta Privata — Accedi",
      hero_cta_secondary: "Scopri le funzioni",
      hero_footnote:
        "L'accesso è attualmente su invito personale. Hai ricevuto un'email di invito? Apri il link per registrarti e scaricare l'app Android.",
      showcase_route: "Torino ↔ Alba · Più semplice e simmetrico",
      showcase_metric: "98% stessa strada al ritorno · 0 ZTL",
      features_heading: "Progettato per una guida serena e prevedibile",
      features_sub:
        "Pensato per le strade del Nord Italia: rotonde, gallerie alpine, colline e centri storici con ZTL.",
      f1_title: "Più semplice, non solo più veloce",
      f1_desc:
        "Riduce svincoli complessi, svolte a sinistra, scorciatoie strette e tornanti ripidi mantenendo tempi reali con traffico in diretta.",
      f2_title: "La stessa strada al ritorno",
      f2_desc:
        "Pianifica andata A→B e ritorno B→A insieme. Ore dopo aver parcheggiato, tocca un solo pulsante per tornare sulla stessa strada che già conosci.",
      f3_title: "ZTL italiane basate su data e ora",
      f3_desc:
        "Verifica gli orari feriali, serali, festivi e del patrono in tutto il Nord Italia sia all'andata che al ritorno, avvisandoti se la destinazione è dentro una ZTL attiva.",
      f4_title: "Android Auto nativo e HUD 3D",
      f4_desc:
        "Navigazione completa sullo schermo dell'auto e sul cruscotto, con uscite delle rotonde, limiti di velocità, autovelox e voce calma in italiano o inglese.",
      f5_title: "Pronto per gallerie e valli",
      f5_desc:
        "Salva automaticamente le mappe offline del tuo corridoio A↔B prima di partire, con avanzamento fluido in galleria e tema notturno automatico.",
      f6_title: "Privacy prima di tutto",
      f6_desc:
        "Zero tracciamento pubblicitario, zero tracce GPS grezze sui server e nessun indirizzo di casa caricato. I tuoi luoghi restano solo sul telefono.",
      login_title: "Accedi a Simple Driving",
      login_desc:
        "Accedi con il tuo account invitato per entrare in Google Play Internal Testing e scaricare l'APK Android.",
      or_email: "oppure accedi con email",
      login_btn: "Accedi",
      forgot_pw: "Password dimenticata?",
      back_home: "Torna alla presentazione",
      invite_title: "Completa la registrazione",
      invite_checking: "Verifica del link di invito in corso…",
      or_set_password: "oppure registrati con password",
      label_name: "Il tuo nome",
      label_choose_pw: "Scegli una password (min 8 caratteri)",
      invite_btn: "Crea account e continua",
      reset_title: "Reimposta password",
      reset_desc_req: "Inserisci l'email del tuo account: ti invieremo un link valido per 1 ora.",
      send_reset_btn: "Invia link di reset",
      label_new_pw: "Nuova password (min 8 caratteri)",
      save_new_pw_btn: "Salva nuova password",
      back_login: "Torna al login",
      portal_sub: "Installa l'app Android per il Nord Italia, Android Auto e la guida semplice.",
      open_admin: "Apri KPI Admin",
      dl_heading: "Scarica Simple Driving per Android",
      dl_desc:
        "Consigliamo Google Play Internal Testing per aggiornamenti automatici e Android Auto senza passaggi extra. In alternativa trovi il download diretto dell'APK firmato.",
      play_cta: "Entra in Google Play Internal Testing",
      apk_cta: "Scarica APK firmato",
      release_pending: "APK v1.0.0 in preparazione — torna a breve",
      meta_version: "Versione:",
      meta_notes: "Novità:",
      meta_sha: "SHA-256 APK:",
      setup_heading: "Guida rapida e Android Auto",
      step_1:
        "<strong>Accedi dal telefono:</strong> Apri Simple Driving ed entra con Google oppure con email e password.",
      step_2:
        "<strong>Pianifica A ↔ B insieme:</strong> Scegli destinazione e livello di calma (Tranquillo / Bilanciato / Veloce+Sim). Le ZTL attive nel Nord Italia vengono evitate automaticamente.",
      step_3:
        "<strong>Collega Android Auto:</strong> Collega il telefono all'auto: Simple Driving appare tra i navigatori con indicazioni chiare e supporto cruscotto.",
      step_4:
        "<strong>Torna dalla stessa strada:</strong> Ore dopo il parcheggio, tocca <strong>Avvia Ritorno</strong> sul telefono o sullo schermo dell'auto.",
      fb_heading: "Segnala un problema percorso o ZTL",
      fb_desc:
        "Hai notato un cambio orario ZTL, una strada stretta o un bug nel Nord Italia? Invialo direttamente all'amministratore.",
      fb_cat: "Categoria",
      fb_opt_route: "Percorso / Semplicità",
      fb_opt_crash: "Bug App / Android Auto",
      fb_opt_other: "Altro",
      fb_corridor: "Tratta (opzionale)",
      fb_msg: "Dettagli",
      fb_send: "Invia segnalazione",
      admin_title: "KPI Admin e Gestione",
      refresh_btn: "Aggiorna",
      kpi_users: "Utenti e Attività",
      kpi_routes: "Percorsi e Latenza",
      kpi_quality: "Qualità Simple Driving",
      kpi_downloads: "Download APK e Segnalazioni",
      budget_title: "Budget Settimanale Traffico Live",
      save_btn: "Salva",
      save_play_btn: "Salva link Play",
      trend_title: "Attività Giornaliera e Versioni App",
      invites_title: "Invita Utenti Beta",
      invites_desc: "Inserisci un'email per inviare il link di invito (Google SSO o password).",
      send_invite_btn: "Invia invito",
      users_title: "Utenti Registrati",
      users_desc: "Gestisci account attivi, versioni app e numero di percorsi per utente.",
      queue_title: "Coda Segnalazioni e Bug",
      queue_desc: "Segnalazioni inviate dall'app Android e dal portale web.",
      footer_privacy: "Telemetria privacy-first · Nessuna traccia GPS salvata sul server",
    },
  };

  const state = {
    lang: detectLanguage(),
    authConfig: { auth_required: true, client_id: null, email_configured: false },
    user: null,
    inviteToken: null,
    adminDays: 30,
    fbFilter: "open",
    trafficPaused: false,
  };

  function detectLanguage() {
    const saved = localStorage.getItem("sd_lang");
    if (saved === "it" || saved === "en") return saved;
    const navLang = (navigator.language || "it").toLowerCase();
    return navLang.startsWith("en") ? "en" : "it";
  }

  function t(key) {
    return (I18N[state.lang] && I18N[state.lang][key]) || I18N.en[key] || key;
  }

  function applyTranslations() {
    document.documentElement.lang = state.lang;
    $("lang-toggle-btn").textContent = state.lang === "it" ? "EN" : "IT";
    document.querySelectorAll("[data-i18n]").forEach((el) => {
      const k = el.getAttribute("data-i18n");
      if (!k) return;
      const val = t(k);
      if (val.includes("<strong>")) {
        el.innerHTML = val;
      } else {
        el.textContent = val;
      }
    });
  }

  function escHtml(s) {
    return String(s ?? "")
      .replaceAll("&", "&amp;")
      .replaceAll("<", "&lt;")
      .replaceAll(">", "&gt;")
      .replaceAll('"', "&quot;");
  }

  function showAlert(id, msg, kind = "error") {
    const el = $(id);
    if (!el) return;
    if (!msg) {
      el.classList.add("hidden");
      return;
    }
    el.className = `alert alert-${kind}`;
    el.textContent = msg;
    el.classList.remove("hidden");
  }

  async function apiFetch(path, opts = {}) {
    const res = await fetch(path, {
      credentials: "same-origin",
      headers: { "Content-Type": "application/json", ...(opts.headers || {}) },
      ...opts,
    });
    const text = await res.text();
    let data = null;
    try {
      data = text ? JSON.parse(text) : null;
    } catch {
      data = { detail: text };
    }
    if (!res.ok) {
      const msg = (data && (data.detail || data.message)) || `HTTP ${res.status}`;
      const err = new Error(msg);
      err.status = res.status;
      throw err;
    }
    return data;
  }

  function updateHeaderNav(activePath) {
    const signedIn = Boolean(state.user && state.user.authenticated);
    const isAdmin = Boolean(signedIn && state.user.is_owner);

    $("nav-home-btn").classList.toggle("hidden", !signedIn);
    $("nav-admin-btn").classList.toggle("hidden", !isAdmin);
    $("nav-signout-btn").classList.toggle("hidden", !signedIn);
    $("nav-signin-btn").classList.toggle("hidden", signedIn);

    $("nav-home-btn").classList.toggle("active", activePath === "/home");
    $("nav-admin-btn").classList.toggle("active", activePath === "/admin");
  }

  function showOnlyView(viewId) {
    ["view-landing", "view-login", "view-invite", "view-reset", "view-portal", "view-admin"].forEach((id) => {
      $(id).classList.toggle("hidden", id !== viewId);
    });
  }

  function navigate(path, { replace = false } = {}) {
    if (replace) {
      window.history.replaceState({}, "", path);
    } else if (window.location.pathname + window.location.search !== path) {
      window.history.pushState({}, "", path);
    }
    window.scrollTo({ top: 0, behavior: "instant" });
    renderRoute();
  }

  function mountGoogleButton(containerId, callback) {
    const el = $(containerId);
    if (!el) return;
    el.innerHTML = "";
    const clientId = state.authConfig && state.authConfig.client_id;
    if (!clientId) return;

    const tryRender = (attemptsLeft) => {
      if (window.google && window.google.accounts && window.google.accounts.id) {
        window.google.accounts.id.initialize({
          client_id: clientId,
          callback,
        });
        window.google.accounts.id.renderButton(el, {
          theme: "outline",
          size: "large",
          shape: "pill",
          width: 340,
          locale: state.lang,
        });
      } else if (attemptsLeft > 0) {
        setTimeout(() => tryRender(attemptsLeft - 1), 250);
      }
    };
    tryRender(16);
  }

  async function renderRoute() {
    const path = window.location.pathname.replace(/\/+$/, "") || "/";
    const qs = new URLSearchParams(window.location.search);
    const signedIn = Boolean(state.user && state.user.authenticated);
    const isAdmin = Boolean(signedIn && state.user.is_owner);

    updateHeaderNav(path);

    if (path === "/invite") {
      showOnlyView("view-invite");
      await loadInviteView(qs.get("token") || "");
      return;
    }

    if (path === "/reset-password") {
      showOnlyView("view-reset");
      setupResetView(qs.get("token") || "");
      return;
    }

    if (path === "/login") {
      if (signedIn) {
        navigate("/home", { replace: true });
        return;
      }
      showOnlyView("view-login");
      showAlert("login-alert", "");
      mountGoogleButton("login-gsi-container", handleGoogleSignIn);
      return;
    }

    if (path === "/admin") {
      if (!signedIn) {
        navigate("/login", { replace: true });
        return;
      }
      if (!isAdmin) {
        navigate("/home", { replace: true });
        return;
      }
      showOnlyView("view-admin");
      await loadAdminDashboard();
      return;
    }

    if (path === "/home") {
      if (!signedIn) {
        navigate("/login", { replace: true });
        return;
      }
      showOnlyView("view-portal");
      await loadMemberPortal();
      return;
    }

    // Root "/" -> Public teaser landing page (even when logged in, user can click App & Download in header)
    showOnlyView("view-landing");
    const ctaBtn = $("hero-signin-btn");
    ctaBtn.textContent = signedIn
      ? state.lang === "it"
        ? "Apri App e Download"
        : "Open App & Download"
      : t("hero_cta_primary");
  }

  async function handleGoogleSignIn(response) {
    showAlert("login-alert", "");
    try {
      await apiFetch("/api/auth/google", {
        method: "POST",
        body: JSON.stringify({ credential: response.credential }),
      });
      await refreshSession();
      navigate(state.user && state.user.is_owner ? "/admin" : "/home");
    } catch (err) {
      showAlert("login-alert", err.message, "error");
    }
  }

  async function loadInviteView(token) {
    state.inviteToken = token;
    $("invite-form-wrap").classList.add("hidden");
    showAlert("invite-alert", "");
    $("invite-subtitle").textContent = t("invite_checking");

    if (!token) {
      $("invite-subtitle").textContent = "";
      showAlert(
        "invite-alert",
        state.lang === "it" ? "Link di invito mancante o non valido." : "Missing or invalid invite link.",
        "error"
      );
      return;
    }

    try {
      const info = await apiFetch(`/api/auth/invite/${encodeURIComponent(token)}`);
      $("invite-email").value = info.email;
      $("invite-subtitle").textContent =
        state.lang === "it"
          ? `Invito valido per ${info.email}. Scegli Google oppure imposta una password.`
          : `Valid invite for ${info.email}. Continue with Google or set a password.`;
      $("invite-form-wrap").classList.remove("hidden");

      mountGoogleButton("invite-gsi-container", async (resp) => {
        showAlert("invite-alert", "");
        try {
          await apiFetch("/api/auth/register/google", {
            method: "POST",
            body: JSON.stringify({ token: state.inviteToken, credential: resp.credential }),
          });
          await refreshSession();
          navigate("/home");
        } catch (err) {
          showAlert("invite-alert", err.message, "error");
        }
      });
    } catch (err) {
      $("invite-subtitle").textContent = "";
      showAlert("invite-alert", err.message, "error");
    }
  }

  function setupResetView(token) {
    showAlert("reset-alert", "");
    const hasToken = Boolean(token && token.length >= 16);
    $("forgot-form").classList.toggle("hidden", hasToken);
    $("complete-reset-form").classList.toggle("hidden", !hasToken);
    $("complete-reset-form").dataset.token = token || "";
    $("reset-desc").textContent = hasToken
      ? state.lang === "it"
        ? "Scegli una nuova password per il tuo account."
        : "Choose a new password for your account."
      : t("reset_desc_req");
  }

  async function loadMemberPortal() {
    const name = (state.user && (state.user.name || state.user.email)) || "";
    $("portal-welcome").textContent = name
      ? state.lang === "it"
        ? `Ciao ${name}`
        : `Welcome, ${name}`
      : state.lang === "it"
        ? "Benvenuto in Simple Driving"
        : "Welcome to Simple Driving";
    $("portal-admin-shortcut").classList.toggle("hidden", !(state.user && state.user.is_owner));

    try {
      const rel = await apiFetch("/api/app/latest");
      const playBtn = $("play-install-btn");
      const apkBtn = $("apk-download-btn");
      const pendingPill = $("no-release-pill");
      const metaBox = $("release-meta-box");

      if (rel.play_internal_url) {
        playBtn.href = rel.play_internal_url;
        playBtn.classList.remove("hidden");
      } else {
        playBtn.classList.add("hidden");
      }

      if (rel.available && rel.apk_download_path) {
        apkBtn.href = rel.apk_download_path;
        apkBtn.textContent =
          state.lang === "it"
            ? `Scarica APK v${rel.version_name}`
            : `Download Signed APK v${rel.version_name}`;
        apkBtn.classList.remove("hidden");
        pendingPill.classList.add("hidden");
        metaBox.classList.remove("hidden");
        $("meta-version-val").textContent = `${rel.version_name} (build ${rel.version_code})`;
        $("meta-notes-val").textContent =
          (state.lang === "it" ? rel.changelog_it : rel.changelog_en) ||
          rel.changelog_en ||
          rel.changelog_it ||
          "—";
        if (rel.sha256) {
          $("meta-sha-row").classList.remove("hidden");
          $("meta-sha-val").textContent = rel.sha256;
        } else {
          $("meta-sha-row").classList.add("hidden");
        }
      } else {
        apkBtn.classList.add("hidden");
        metaBox.classList.add("hidden");
        pendingPill.classList.toggle("hidden", Boolean(rel.play_internal_url));
      }
    } catch (err) {
      console.warn("Could not fetch latest release:", err);
    }
  }

  async function loadAdminDashboard() {
    showAlert("admin-alert", "");
    try {
      const [kpis, invites, users, settings, feedback] = await Promise.all([
        apiFetch(`/api/admin/kpis?days=${state.adminDays}`),
        apiFetch("/api/admin/invites"),
        apiFetch("/api/admin/users"),
        apiFetch("/api/admin/settings"),
        apiFetch(`/api/admin/feedback${state.fbFilter !== "all" ? `?status=${state.fbFilter}` : ""}`),
      ]);

      renderAdminKpis(kpis, settings);
      renderAdminInvites(invites);
      renderAdminUsers(users);
      renderAdminFeedback(feedback);
    } catch (err) {
      showAlert("admin-alert", err.message, "error");
    }
  }

  function renderAdminKpis(kpis, settings) {
    const u = kpis.users_and_invites || {};
    const c = kpis.cost_and_ops || {};
    const q = kpis.driving_quality || {};
    const f = kpis.feedback_summary || {};
    const b = (settings && settings.weekly_traffic_budget) || c.weekly_traffic_budget || {};

    $("admin-meta-sub").textContent = `Privacy-first aggregates (${kpis.window_days}d) · Storage: ${kpis.storage_mode}`;

    $("kpi-active-users").textContent = `${u.active_users ?? 0}`;
    $("kpi-users-sub").textContent = `DAU ${u.dau ?? 0} · WAU ${u.wau ?? 0} · MAU ${u.mau ?? 0} · ${u.pending_invites ?? 0} pending`;

    $("kpi-routes-planned").textContent = `${c.routes_planned ?? 0}`;
    $("kpi-routes-sub").textContent = `Cache ${c.cache_hit_pct ?? 0}% · Avg ${c.avg_solver_latency_ms ?? 0} ms · Err ${c.error_rate_pct ?? 0}%`;

    const pickTxt = q.simplest_pick_pct != null ? `${q.simplest_pick_pct}%` : "—";
    const symTxt = q.avg_symmetry_pct != null ? `${q.avg_symmetry_pct}%` : "—";
    $("kpi-simplest-pct").textContent = pickTxt;
    $("kpi-quality-sub").textContent = `Symmetry ${symTxt} · ${q.ztl_blocks ?? 0} ZTL blocked · ${q.off_route_reroutes ?? 0} reroutes`;

    $("kpi-apk-downloads").textContent = `${u.apk_downloads ?? 0}`;
    $("kpi-downloads-sub").textContent = `${f.open_count ?? 0} open issues / ${f.total_count ?? 0} total`;

    // Weekly Budget Meter & Controls
    const used = Number(b.used_7d || 0);
    const cap = Number(b.limit_7d || settings.weekly_traffic_cap || 1690);
    const pct = cap > 0 ? Math.min(100, Math.round((100 * used) / cap)) : 100;
    const estMonthlyUsd = Math.max(0, ((used * 4.33 - 5000) / 1000) * 10);

    state.trafficPaused = Boolean(settings.traffic_paused);
    const badge = $("traffic-state-badge");
    badge.textContent = state.trafficPaused ? "Paused" : "Live";
    badge.className = `badge ${state.trafficPaused ? "badge-amber" : "badge-green"}`;
    $("toggle-traffic-pause-btn").textContent = state.trafficPaused
      ? "Resume Live Traffic"
      : "Pause Live Traffic";
    $("admin-weekly-cap-input").value = cap;
    $("admin-play-url-input").value = settings.play_internal_url || "";

    $("budget-summary-text").textContent = state.trafficPaused
      ? "Live traffic calls are paused — app uses offline road estimates."
      : `Est. monthly Google Routes spend: ~$${estMonthlyUsd.toFixed(2)} (hard cap $25/mo).`;
    const fill = $("budget-bar-fill");
    fill.style.width = `${pct}%`;
    fill.className = `budget-bar-fill ${pct >= 90 ? "danger" : pct >= 70 ? "warn" : ""}`;
    $("budget-used-label").textContent = `${used.toLocaleString()} calls (7d)`;
    $("budget-cap-label").textContent = `${cap.toLocaleString()} weekly cap`;

    // Version adoption summary + SVG bar chart
    const verPairs = Object.entries(u.version_adoption || {})
      .map(([v, cnt]) => `${v}: ${cnt}`)
      .join(" · ");
    $("version-adoption-text").textContent = verPairs ? `App versions — ${verPairs}` : "No active app sessions yet.";
    renderDailyChart(kpis.daily_series || []);
  }

  function renderDailyChart(series) {
    const box = $("daily-chart-box");
    if (!series.length) {
      box.innerHTML = `<p class="muted" style="padding:24px 0;text-align:center">No route activity recorded in this window yet.</p>`;
      return;
    }
    const maxVal = Math.max(1, ...series.map((d) => Number(d.routes_planned || 0)));
    const w = 480;
    const h = 136;
    const barGap = 4;
    const barW = Math.max(6, Math.floor((w - 20) / series.length) - barGap);
    const bars = series
      .map((d, i) => {
        const val = Number(d.routes_planned || 0);
        const bh = Math.max(4, Math.round(((h - 28) * val) / maxVal));
        const x = 10 + i * (barW + barGap);
        const y = h - 22 - bh;
        return `<g>
          <rect x="${x}" y="${y}" width="${barW}" height="${bh}" rx="3" fill="#1a73e8" opacity="0.88">
            <title>${escHtml(d.date)}: ${val} routes, ${d.active_users} active users</title>
          </rect>
        </g>`;
      })
      .join("");
    const firstDate = escHtml(series[0].date.slice(5));
    const lastDate = escHtml(series[series.length - 1].date.slice(5));
    box.innerHTML = `<svg viewBox="0 0 ${w} ${h}" style="width:100%;height:auto;display:block">
      <line x1="10" y1="${h - 22}" x2="${w - 10}" y2="${h - 22}" stroke="#dfe3e8" stroke-width="1" />
      ${bars}
      <text x="10" y="${h - 6}" font-size="10" fill="#76808d">${firstDate}</text>
      <text x="${w - 10}" y="${h - 6}" text-anchor="end" font-size="10" fill="#76808d">${lastDate} (max ${maxVal}/day)</text>
    </svg>`;
  }

  function renderAdminInvites(invites) {
    const tbody = $("admin-invites-tbody");
    if (!invites.length) {
      tbody.innerHTML = `<tr><td colspan="3" class="muted">No invites sent yet.</td></tr>`;
      return;
    }
    tbody.innerHTML = invites
      .slice(0, 40)
      .map((inv) => {
        const st = inv.status || "pending";
        const badgeCls =
          st === "accepted" ? "badge-green" : st === "pending" ? "badge-amber" : "badge-neutral";
        const actions =
          st === "pending"
            ? `<button class="btn btn-secondary btn-xs" data-resend-inv="${escHtml(inv.token_hash)}">Resend</button>
               <button class="btn btn-danger btn-xs" data-revoke-inv="${escHtml(inv.token_hash)}">Revoke</button>`
            : `<span class="muted">—</span>`;
        return `<tr>
          <td><strong>${escHtml(inv.email)}</strong></td>
          <td><span class="badge ${badgeCls}">${escHtml(st)}</span></td>
          <td style="white-space:nowrap">${actions}</td>
        </tr>`;
      })
      .join("");
  }

  function renderAdminUsers(users) {
    const tbody = $("admin-users-tbody");
    if (!users.length) {
      tbody.innerHTML = `<tr><td colspan="5" class="muted">No registered users yet.</td></tr>`;
      return;
    }
    tbody.innerHTML = users
      .map((u) => {
        const isOwner = u.role === "admin";
        const active = (u.status || "active") === "active";
        const badgeCls = active ? "badge-green" : "badge-red";
        const actions = isOwner
          ? `<span class="badge badge-neutral">Admin</span>`
          : `<button class="btn btn-secondary btn-xs" data-toggle-user="${escHtml(u.email)}" data-next-status="${active ? "disabled" : "active"}">${active ? "Disable" : "Enable"}</button>
             <button class="btn btn-danger btn-xs" data-delete-user="${escHtml(u.email)}">Delete</button>`;
        return `<tr>
          <td><strong>${escHtml(u.name || u.email)}</strong><div class="muted" style="font-size:0.75rem">${escHtml(u.email)}</div></td>
          <td>${Number(u.route_count_total || 0)}</td>
          <td><span class="mono">${escHtml(u.last_app_version || "web")}</span></td>
          <td><span class="badge ${badgeCls}">${escHtml(u.status || "active")}</span></td>
          <td style="white-space:nowrap">${actions}</td>
        </tr>`;
      })
      .join("");
  }

  function renderAdminFeedback(items) {
    const tbody = $("admin-feedback-tbody");
    if (!items.length) {
      tbody.innerHTML = `<tr><td colspan="5" class="muted">No reports in this filter.</td></tr>`;
      return;
    }
    tbody.innerHTML = items
      .map((fb) => {
        const isOpen = (fb.status || "open") === "open";
        const fid = fb.id || fb._id;
        return `<tr>
          <td><span class="badge badge-neutral">${escHtml(fb.category)}</span></td>
          <td>${escHtml(fb.message)}<div class="muted" style="font-size:0.75rem">${escHtml(fb.user_email || "")}</div></td>
          <td>${escHtml(fb.corridor_label || "—")}<div class="mono">${escHtml(fb.app_version || "")}</div></td>
          <td><span class="badge ${isOpen ? "badge-amber" : "badge-green"}">${escHtml(fb.status || "open")}</span></td>
          <td>
            <button class="btn btn-secondary btn-xs" data-fb-id="${escHtml(fid)}" data-fb-next="${isOpen ? "resolved" : "open"}">
              ${isOpen ? "Resolve" : "Reopen"}
            </button>
          </td>
        </tr>`;
      })
      .join("");
  }

  async function refreshSession() {
    try {
      const [cfg, me] = await Promise.all([apiFetch("/api/auth/config"), apiFetch("/api/auth/me")]);
      state.authConfig = cfg;
      state.user = me;
    } catch {
      state.user = { authenticated: false };
    }
  }

  function bindEvents() {
    window.addEventListener("popstate", () => renderRoute());

    $("lang-toggle-btn").addEventListener("click", () => {
      state.lang = state.lang === "it" ? "en" : "it";
      localStorage.setItem("sd_lang", state.lang);
      applyTranslations();
      renderRoute();
    });

    $("brand-home-link").addEventListener("click", (e) => {
      e.preventDefault();
      navigate("/");
    });
    $("nav-home-btn").addEventListener("click", () => navigate("/home"));
    $("nav-admin-btn").addEventListener("click", () => navigate("/admin"));
    $("portal-admin-shortcut").addEventListener("click", () => navigate("/admin"));
    $("nav-signin-btn").addEventListener("click", () => navigate("/login"));
    $("hero-signin-btn").addEventListener("click", () => {
      navigate(state.user && state.user.authenticated ? "/home" : "/login");
    });
    $("goto-forgot-link").addEventListener("click", (e) => {
      e.preventDefault();
      navigate("/reset-password");
    });
    $("back-landing-link").addEventListener("click", (e) => {
      e.preventDefault();
      navigate("/");
    });
    $("reset-back-login").addEventListener("click", (e) => {
      e.preventDefault();
      navigate("/login");
    });

    $("nav-signout-btn").addEventListener("click", async () => {
      await apiFetch("/api/auth/logout", { method: "POST" }).catch(() => {});
      await refreshSession();
      navigate("/");
    });

    // Email + Password Login
    $("login-form").addEventListener("submit", async (e) => {
      e.preventDefault();
      showAlert("login-alert", "");
      try {
        await apiFetch("/api/auth/login", {
          method: "POST",
          body: JSON.stringify({
            email: $("login-email").value.trim(),
            password: $("login-password").value,
          }),
        });
        await refreshSession();
        navigate(state.user && state.user.is_owner ? "/admin" : "/home");
      } catch (err) {
        showAlert("login-alert", err.message, "error");
      }
    });

    // Invite Registration with Password
    $("invite-register-form").addEventListener("submit", async (e) => {
      e.preventDefault();
      showAlert("invite-alert", "");
      try {
        await apiFetch("/api/auth/register/password", {
          method: "POST",
          body: JSON.stringify({
            token: state.inviteToken,
            name: $("invite-name").value.trim(),
            password: $("invite-password").value,
          }),
        });
        await refreshSession();
        navigate("/home");
      } catch (err) {
        showAlert("invite-alert", err.message, "error");
      }
    });

    // Forgot & Complete Password Reset
    $("forgot-form").addEventListener("submit", async (e) => {
      e.preventDefault();
      showAlert("reset-alert", "");
      try {
        await apiFetch("/api/auth/forgot-password", {
          method: "POST",
          body: JSON.stringify({ email: $("forgot-email").value.trim(), lang: state.lang }),
        });
        showAlert(
          "reset-alert",
          state.lang === "it"
            ? "Se l'email esiste, abbiamo inviato un link di reset valido 1 ora."
            : "If that account exists, a 1-hour reset link has been sent.",
          "success"
        );
      } catch (err) {
        showAlert("reset-alert", err.message, "error");
      }
    });

    $("complete-reset-form").addEventListener("submit", async (e) => {
      e.preventDefault();
      showAlert("reset-alert", "");
      try {
        await apiFetch("/api/auth/reset-password", {
          method: "POST",
          body: JSON.stringify({
            token: $("complete-reset-form").dataset.token,
            new_password: $("new-password").value,
          }),
        });
        showAlert(
          "reset-alert",
          state.lang === "it" ? "Password aggiornata! Ora puoi accedere." : "Password updated! You can now sign in.",
          "success"
        );
        setTimeout(() => navigate("/login"), 1200);
      } catch (err) {
        showAlert("reset-alert", err.message, "error");
      }
    });

    // Member Feedback Form
    $("portal-feedback-form").addEventListener("submit", async (e) => {
      e.preventDefault();
      showAlert("fb-alert", "");
      try {
        await apiFetch("/api/feedback", {
          method: "POST",
          body: JSON.stringify({
            category: $("fb-category").value,
            corridor_label: $("fb-corridor").value.trim(),
            message: $("fb-message").value.trim(),
            app_version: "web-portal",
          }),
        });
        $("fb-message").value = "";
        showAlert(
          "fb-alert",
          state.lang === "it" ? "Segnalazione inviata — grazie!" : "Report submitted — thank you!",
          "success"
        );
      } catch (err) {
        showAlert("fb-alert", err.message, "error");
      }
    });

    // Admin KPI Window Pills & Refresh
    document.querySelectorAll("[data-days]").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.adminDays = Number(btn.getAttribute("data-days")) || 30;
        document.querySelectorAll("[data-days]").forEach((b) => b.classList.toggle("active", b === btn));
        loadAdminDashboard();
      });
    });

    $("admin-refresh-btn").addEventListener("click", () => loadAdminDashboard());

    // Admin Send Invite
    $("admin-invite-form").addEventListener("submit", async (e) => {
      e.preventDefault();
      showAlert("admin-alert", "");
      try {
        const res = await apiFetch("/api/admin/invites", {
          method: "POST",
          body: JSON.stringify({
            email: $("admin-invite-email").value.trim(),
            lang: $("admin-invite-lang").value,
          }),
        });
        $("admin-invite-email").value = "";
        const delivered = res.email_delivery && res.email_delivery.sent;
        $("admin-invite-msg").textContent = delivered
          ? `Invite email sent to ${res.invite.email}. You can also copy the link below:`
          : `Invite created for ${res.invite.email} (email provider not configured yet — share this link directly):`;
        $("admin-invite-url-copy").value = res.invite_url;
        $("admin-invite-result").classList.remove("hidden");
        await loadAdminDashboard();
      } catch (err) {
        showAlert("admin-alert", err.message, "error");
      }
    });

    $("copy-invite-url-btn").addEventListener("click", async () => {
      const val = $("admin-invite-url-copy").value;
      if (!val) return;
      await navigator.clipboard.writeText(val).catch(() => {});
      $("copy-invite-url-btn").textContent = "Copied ✓";
      setTimeout(() => ($("copy-invite-url-btn").textContent = "Copy"), 1500);
    });

    // Admin Traffic Budget Controls
    $("toggle-traffic-pause-btn").addEventListener("click", async () => {
      try {
        await apiFetch("/api/admin/settings", {
          method: "PATCH",
          body: JSON.stringify({ traffic_paused: !state.trafficPaused }),
        });
        await loadAdminDashboard();
      } catch (err) {
        showAlert("admin-alert", err.message, "error");
      }
    });

    $("save-budget-cap-btn").addEventListener("click", async () => {
      const cap = Number($("admin-weekly-cap-input").value);
      if (Number.isNaN(cap) || cap < 0) return;
      try {
        await apiFetch("/api/admin/settings", {
          method: "PATCH",
          body: JSON.stringify({ weekly_traffic_cap: cap }),
        });
        await loadAdminDashboard();
      } catch (err) {
        showAlert("admin-alert", err.message, "error");
      }
    });

    $("save-play-url-btn").addEventListener("click", async () => {
      try {
        await apiFetch("/api/admin/settings", {
          method: "PATCH",
          body: JSON.stringify({ play_internal_url: $("admin-play-url-input").value.trim() }),
        });
        showAlert("admin-alert", "Google Play Internal Testing URL saved.", "success");
      } catch (err) {
        showAlert("admin-alert", err.message, "error");
      }
    });

    // Feedback filter pills
    document.querySelectorAll("[data-fb-filter]").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.fbFilter = btn.getAttribute("data-fb-filter") || "open";
        document.querySelectorAll("[data-fb-filter]").forEach((b) => b.classList.toggle("active", b === btn));
        loadAdminDashboard();
      });
    });

    // Delegated Admin Table Actions (Invites, Users, Feedback)
    $("view-admin").addEventListener("click", async (e) => {
      const resendId = e.target.getAttribute && e.target.getAttribute("data-resend-inv");
      const revokeId = e.target.getAttribute && e.target.getAttribute("data-revoke-inv");
      const toggleUser = e.target.getAttribute && e.target.getAttribute("data-toggle-user");
      const deleteUser = e.target.getAttribute && e.target.getAttribute("data-delete-user");
      const fbId = e.target.getAttribute && e.target.getAttribute("data-fb-id");

      try {
        if (resendId) {
          const res = await apiFetch(`/api/admin/invites/${encodeURIComponent(resendId)}/resend`, { method: "POST" });
          $("admin-invite-msg").textContent = `Fresh invite link generated for ${res.invite.email}:`;
          $("admin-invite-url-copy").value = res.invite_url;
          $("admin-invite-result").classList.remove("hidden");
          await loadAdminDashboard();
        } else if (revokeId) {
          await apiFetch(`/api/admin/invites/${encodeURIComponent(revokeId)}`, { method: "DELETE" });
          await loadAdminDashboard();
        } else if (toggleUser) {
          const next = e.target.getAttribute("data-next-status");
          await apiFetch(`/api/admin/users/${encodeURIComponent(toggleUser)}`, {
            method: "PATCH",
            body: JSON.stringify({ status: next }),
          });
          await loadAdminDashboard();
        } else if (deleteUser) {
          if (!window.confirm(`Remove user ${deleteUser}?`)) return;
          await apiFetch(`/api/admin/users/${encodeURIComponent(deleteUser)}`, { method: "DELETE" });
          await loadAdminDashboard();
        } else if (fbId) {
          const next = e.target.getAttribute("data-fb-next");
          await apiFetch(`/api/admin/feedback/${encodeURIComponent(fbId)}`, {
            method: "PATCH",
            body: JSON.stringify({ status: next }),
          });
          await loadAdminDashboard();
        }
      } catch (err) {
        showAlert("admin-alert", err.message, "error");
      }
    });
  }

  async function init() {
    applyTranslations();
    bindEvents();
    await refreshSession();
    await renderRoute();
  }

  init();
})();
