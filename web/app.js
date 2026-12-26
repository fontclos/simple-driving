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
      hero_cta_secondary: "See it in action",
      hero_footnote:
        "Access is currently by personal invite. Have an invite email? Open the link inside to register and download the Android app.",
      badge_android_auto: "Android Auto",
      proof_ztl: "GIS-verified ZTLs across 30 cities",
      proof_sym: "Outbound & return planned together",
      proof_auto: "Phone HUD & native Android Auto",
      proof_privacy: "GPS tracks or home addresses stored",
      features_heading: "Real screens from Northern Italy's roads",
      features_sub:
        "Every route, ZTL boundary, roundabout exit, and Android Auto view below comes directly from Simple Driving's live Northern Italy routing engine. Tap any screen to inspect it full-size.",
      s1_title: "Simplest road out, same familiar road back",
      s1_desc:
        "Instead of chasing a 4-minute shortcut through narrow backroads and awkward merges, Simple Driving pairs your outbound A→B and return B→A routes into one calm, high-symmetry corridor.",
      s1_p1: "Side-by-side comparison of Simplest Symmetric vs. Fastest baseline with live traffic ETAs",
      s1_p2: "Always-calm arterial preference — fewer sharp turns, fewer lane merges, fewer surprises",
      s1_p3: "Return leg B→A is cached offline on your phone so one tap brings you home hours later",
      shot_roundtrip_caption: "Torino ↔ Alba · 100% same road back, return leg cached offline",
      s2_title: "Time-aware Italian ZTL avoidance",
      s2_desc:
        "Active ZTL cameras are evaluated against your exact departure and return times in Rome local time — including weekdays, night windows, Italian public holidays, and daylight saving time.",
      s2_p1: "51 official municipal GIS & OSM zones across 30 Northern Italy cities (Torino, Milano, Bologna, Bergamo, Verona, Padova…)",
      s2_p2: "Routes automatically detour around active camera gates with 0 m intrusion",
      s2_p3: "If your destination sits inside an active ZTL, routing still completes with a clear localized warning",
      shot_ztl_caption: "Torino at Tue 08:30 · Official 5T ZTL Centrale & Romana polygons bypassed cleanly",
      s3_title: "Clear 3D turn-by-turn HUD & autovelox alerts",
      s3_desc:
        "Built for glanceability at highway and city speeds: high-contrast maneuver cards, Italian roundabout exit counts, posted speed limits, and calm Italian or English voice prompts.",
      s3_p1: "Explicit roundabout exit badges (e.g. Exit 2) plus a \"Then\" preview for the following turn",
      s3_p2: "Authentic Italian circular speed limit sign paired with live GPS speed and OSM speed-camera warnings",
      s3_p3: "Off-route rerouting pulls you calmly back onto your simple corridor rather than cutting through alleys",
      shot_hud_caption: "3D Driving HUD · Roundabout exit badge, Italian speed sign & 350 m speed-camera alert",
      s4_title: "Native Android Auto, designed like Google Maps",
      s4_desc:
        "Plug into your car or connect wirelessly: Simple Driving runs natively on your head unit with clean map pan/zoom controls, route overview, active ZTL shading, and one-tap Return Trip when parked.",
      s4_p1: "Clean home screen with Home, Work, Recent places, and instant Return Trip — zero clutter",
      s4_p2: "Interactive MapActionStrip (Pan, Zoom +, −, Re-center) and Route Overview toggle",
      s4_p3: "Compatible across Android Auto head units from Car App API 1 through 7",
      shot_auto_caption: "Android Auto · Widescreen turn card, MapActionStrip & cached B→A return status",
      f5_title: "Tunnel & valley resilience",
      f5_desc:
        "Automatically caches your active A↔B corridor map tiles on your phone before you roll out, with smooth tunnel dead-reckoning and automatic dark night mode.",
      f6_title: "Live traffic, smart fallback",
      f6_desc:
        "Uses live Google Routes traffic ETAs by default with an automatic offline GraphHopper fallback if signal drops in Alpine valleys or tunnels.",
      f7_title: "Privacy-first by design",
      f7_desc:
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
        "<strong>Plan A ↔ B together:</strong> Pick your destination and Simple Driving automatically finds the calmest symmetric route, avoiding active Northern Italy ZTLs for both legs.",
      step_3:
        "<strong>Connect to Android Auto:</strong> Plug into your car (or connect wirelessly) — Simple Driving appears right in your car's Navigation apps with live turn cards and cluster guidance.",
      step_4:
        "<strong>Drive home on the same road:</strong> Hours after parking, tap <strong>Start Return Trip</strong> on your phone or car screen.",
      fb_heading: "Report a Route or ZTL Issue",
      fb_desc:
        "Spotted a changed ZTL schedule, narrow road, or routing glitch in Northern Italy? Send it straight to the admin queue.",
      fb_cat: "Category",
      fb_opt_route: "Route / Simplicity",
      fb_opt_ztl: "ZTL Schedule / Zone",
      fb_opt_crash: "App / Android Auto bug",
      fb_opt_other: "Other",
      fb_corridor: "Corridor (optional)",
      fb_msg: "Details",
      fb_send: "Send report",
      admin_title: "Admin KPIs & Operations",
      win_7: "7d",
      win_30: "30d",
      win_90: "90d",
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
      copy_btn: "Copy",
      copied_btn: "Copied ✓",
      ph_email: "you@example.com",
      ph_invite_email: "friend@example.com",
      ph_weekly_cap: "Weekly cap",
      th_status: "Status",
      th_actions: "Actions",
      th_user: "User",
      th_routes: "Routes",
      th_category: "Category",
      th_message: "Message",
      th_corridor_ver: "Corridor / Version",
      filter_open: "Open",
      filter_resolved: "Resolved",
      filter_all: "All",
      footer_brand: "Simple Driving · Northern Italy Beta",
      footer_privacy: "Privacy-first telemetry · Zero raw GPS tracks stored on server",
      footer_policy_link: "Privacy Policy",
      page_title: "Simple Driving — Calm, Symmetric Driving for Northern Italy",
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
      hero_cta_secondary: "Guarda come funziona",
      hero_footnote:
        "L'accesso è attualmente su invito personale. Hai ricevuto un'email di invito? Apri il link per registrarti e scaricare l'app Android.",
      badge_android_auto: "Android Auto",
      proof_ztl: "ZTL verificate GIS in 30 città",
      proof_sym: "Andata e ritorno pianificati insieme",
      proof_auto: "HUD 3D su telefono e Android Auto",
      proof_privacy: "Tracce GPS o indirizzi salvati sui server",
      features_heading: "Schermate reali sulle strade del Nord Italia",
      features_sub:
        "Ogni percorso, confine ZTL, uscita di rotonda e vista Android Auto qui sotto arriva direttamente dal motore live di Simple Driving. Tocca qualsiasi schermata per ingrandirla.",
      s1_title: "La strada più semplice all'andata, la stessa al ritorno",
      s1_desc:
        "Invece di inseguire scorciatoie di 4 minuti su stradine strette e svincoli complessi, Simple Driving abbina andata A→B e ritorno B→A in un unico corridoio calmo e simmetrico.",
      s1_p1: "Confronto affiancato tra Più semplice e Più veloce con tempi reali del traffico live",
      s1_p2: "Preferenza automatica per arterie scorrevoli — meno svolte brusche, meno immissioni, meno sorprese",
      s1_p3: "Il ritorno B→A resta salvato offline sul telefono: ore dopo basta un tocco per rientrare",
      shot_roundtrip_caption: "Torino ↔ Alba · 100% stessa strada al ritorno, tratta salvata offline",
      s2_title: "ZTL italiane calcolate su giorno e ora reali",
      s2_desc:
        "I varchi ZTL vengono verificati sull'orario esatto di partenza e ritorno (ora locale di Roma), inclusi giorni feriali, fasce notturne, festivi nazionali e ora legale.",
      s2_p1: "51 zone ufficiali da dati GIS comunali e OSM in 30 città del Nord Italia (Torino, Milano, Bologna, Bergamo, Verona, Padova…)",
      s2_p2: "Deviazione automatica attorno ai varchi attivi con 0 m dentro la ZTL",
      s2_p3: "Se la destinazione è dentro una ZTL attiva, il percorso arriva comunque con un avviso chiaro",
      shot_ztl_caption: "Torino mar 08:30 · Poligoni ufficiali 5T ZTL Centrale e Romana aggirati con 0 varchi",
      s3_title: "HUD 3D turn-by-turn chiaro e avvisi autovelox",
      s3_desc:
        "Progettato per leggersi in un attimo alla guida: banner verdi ad alto contrasto, numero uscita nelle rotonde, limiti di velocità italiani e voce calma in italiano o inglese.",
      s3_p1: "Badge esplicito per l'uscita della rotonda (es. 2ª uscita) e anteprima «Poi» della svolta successiva",
      s3_p2: "Cartello italiano del limite di velocità con velocità GPS reale e avvisi autovelox da OpenStreetMap",
      s3_p3: "Se sbagli svolta, il ricalcolo ti riporta dolcemente sul corridoio semplice senza infilarti in vicoli",
      shot_hud_caption: "HUD 3D · Uscita rotonda, limite di velocità italiano e avviso autovelox a 350 m",
      s4_title: "Android Auto nativo, familiare come Google Maps",
      s4_desc:
        "Collega il telefono via cavo o wireless: Simple Driving gira nativamente sullo schermo dell'auto con controlli mappa Pan/Zoom, vista panoramica, ZTL attive e ritorno in un tocco.",
      s4_p1: "Schermata iniziale pulita con Casa, Lavoro, Recenti e Ritorno rapido — zero distrazioni",
      s4_p2: "Controlli mappa interattivi (Sposta, Zoom +, −, Ricentra) e pulsante Panoramica percorso",
      s4_p3: "Compatibile con tutti i sistemi Android Auto da Car App API 1 a 7",
      shot_auto_caption: "Android Auto · Scheda svolta widescreen, controlli mappa e ritorno B→A pronto",
      f5_title: "Pronto per gallerie e valli",
      f5_desc:
        "Salva automaticamente le mappe offline del tuo corridoio A↔B prima di partire, con avanzamento fluido in galleria e tema notturno automatico.",
      f6_title: "Traffico live, fallback automatico",
      f6_desc:
        "Usa i tempi di traffico live Google Routes di default, passando automaticamente al calcolo offline GraphHopper se cade il segnale in montagna.",
      f7_title: "Privacy prima di tutto",
      f7_desc:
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
        "<strong>Pianifica A ↔ B insieme:</strong> Scegli la destinazione e Simple Driving trova automaticamente il percorso più calmo e simmetrico, evitando le ZTL attive nel Nord Italia.",
      step_3:
        "<strong>Collega Android Auto:</strong> Collega il telefono all'auto: Simple Driving appare tra i navigatori con indicazioni chiare e supporto cruscotto.",
      step_4:
        "<strong>Torna dalla stessa strada:</strong> Ore dopo il parcheggio, tocca <strong>Avvia Ritorno</strong> sul telefono o sullo schermo dell'auto.",
      fb_heading: "Segnala un problema percorso o ZTL",
      fb_desc:
        "Hai notato un cambio orario ZTL, una strada stretta o un bug nel Nord Italia? Invialo direttamente all'amministratore.",
      fb_cat: "Categoria",
      fb_opt_route: "Percorso / Semplicità",
      fb_opt_ztl: "Orario / Zona ZTL",
      fb_opt_crash: "Bug App / Android Auto",
      fb_opt_other: "Altro",
      fb_corridor: "Tratta (opzionale)",
      fb_msg: "Dettagli",
      fb_send: "Invia segnalazione",
      admin_title: "KPI Admin e Gestione",
      win_7: "7g",
      win_30: "30g",
      win_90: "90g",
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
      copy_btn: "Copia",
      copied_btn: "Copiato ✓",
      ph_email: "tu@esempio.it",
      ph_invite_email: "amico@esempio.it",
      ph_weekly_cap: "Limite sett.",
      th_status: "Stato",
      th_actions: "Azioni",
      th_user: "Utente",
      th_routes: "Percorsi",
      th_category: "Categoria",
      th_message: "Messaggio",
      th_corridor_ver: "Tratta / Versione",
      filter_open: "Aperte",
      filter_resolved: "Risolte",
      filter_all: "Tutte",
      footer_brand: "Simple Driving · Beta Nord Italia",
      footer_privacy: "Telemetria privacy-first · Nessuna traccia GPS salvata sul server",
      footer_policy_link: "Privacy",
      page_title: "Simple Driving — Guida Semplice e Simmetrica nel Nord Italia",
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

  function shotUrlFor(name) {
    const suffix = state.lang === "en" ? "-en" : "";
    return `/screenshots/screen-${name}${suffix}.png`;
  }

  function applyTranslations() {
    document.documentElement.lang = state.lang;
    document.title = t("page_title");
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
    document.querySelectorAll("[data-i18n-placeholder]").forEach((el) => {
      const k = el.getAttribute("data-i18n-placeholder");
      if (k) el.setAttribute("placeholder", t(k));
    });
    document.querySelectorAll("img[data-shot]").forEach((img) => {
      const name = img.getAttribute("data-shot");
      if (name) img.src = shotUrlFor(name);
    });
    document.querySelectorAll("[data-lightbox-src][data-shot]").forEach((btn) => {
      const name = btn.getAttribute("data-shot");
      if (name) btn.setAttribute("data-lightbox-src", shotUrlFor(name));
    });
    const ctaBtn = $("hero-signin-btn");
    if (ctaBtn && state.user && state.user.authenticated) {
      ctaBtn.textContent = state.lang === "it" ? "Apri App e Download" : "Open App & Download";
    }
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
    $("nav-signin-btn").classList.toggle("hidden", signedIn || activePath === "/login");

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

  function mountGoogleButton(containerId, blockId, callback) {
    const el = $(containerId);
    const block = $(blockId);
    if (!el) return;
    el.innerHTML = "";
    if (block) block.classList.add("hidden");
    const clientId = state.authConfig && state.authConfig.client_id;
    if (!clientId) return;

    const tryRender = (attemptsLeft) => {
      if (window.google && window.google.accounts && window.google.accounts.id) {
        if (block) block.classList.remove("hidden");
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
      mountGoogleButton("login-gsi-container", "login-gsi-block", handleGoogleSignIn);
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

      mountGoogleButton("invite-gsi-container", "invite-gsi-block", async (resp) => {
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
    const isIt = state.lang === "it";
    const numLocale = isIt ? "it-IT" : "en-US";
    const u = kpis.users_and_invites || {};
    const c = kpis.cost_and_ops || {};
    const q = kpis.driving_quality || {};
    const f = kpis.feedback_summary || {};
    const b = (settings && settings.weekly_traffic_budget) || c.weekly_traffic_budget || {};

    const storageLabel =
      kpis.storage_mode === "memory"
        ? isIt
          ? "memoria"
          : "memory"
        : "Firestore";
    $("admin-meta-sub").textContent = isIt
      ? `Aggregati privacy-first (${kpis.window_days}g) · Archivio: ${storageLabel}`
      : `Privacy-first aggregates (${kpis.window_days}d) · Storage: ${storageLabel}`;

    $("kpi-active-users").textContent = `${u.active_users ?? 0}`;
    $("kpi-users-sub").textContent = isIt
      ? `DAU ${u.dau ?? 0} · WAU ${u.wau ?? 0} · MAU ${u.mau ?? 0} · ${u.pending_invites ?? 0} in attesa`
      : `DAU ${u.dau ?? 0} · WAU ${u.wau ?? 0} · MAU ${u.mau ?? 0} · ${u.pending_invites ?? 0} pending`;

    $("kpi-routes-planned").textContent = `${c.routes_planned ?? 0}`;
    $("kpi-routes-sub").textContent = isIt
      ? `Cache ${c.cache_hit_pct ?? 0}% · Media ${c.avg_solver_latency_ms ?? 0} ms · Errori ${c.error_rate_pct ?? 0}%`
      : `Cache ${c.cache_hit_pct ?? 0}% · Avg ${c.avg_solver_latency_ms ?? 0} ms · Err ${c.error_rate_pct ?? 0}%`;

    const hasPick = q.simplest_pick_pct != null;
    const symTxt = q.avg_symmetry_pct != null ? `${q.avg_symmetry_pct}%` : "—";
    const headlineVal = hasPick ? `${q.simplest_pick_pct}%` : symTxt;
    $("kpi-simplest-pct").textContent = headlineVal;
    const ztlCnt = q.ztl_blocks ?? 0;
    const rrCnt = q.off_route_reroutes ?? 0;
    $("kpi-quality-sub").textContent = isIt
      ? hasPick
        ? `Simmetria ${symTxt} · ${ztlCnt} ZTL evitate · ${rrCnt} ${rrCnt === 1 ? "ricalcolo" : "ricalcoli"}`
        : `Simmetria media · ${ztlCnt} ZTL evitate · ${rrCnt} ${rrCnt === 1 ? "ricalcolo" : "ricalcoli"}`
      : hasPick
        ? `Symmetry ${symTxt} · ${ztlCnt} ZTL blocked · ${rrCnt} ${rrCnt === 1 ? "reroute" : "reroutes"}`
        : `Avg symmetry · ${ztlCnt} ZTL blocked · ${rrCnt} ${rrCnt === 1 ? "reroute" : "reroutes"}`;

    $("kpi-apk-downloads").textContent = `${u.apk_downloads ?? 0}`;
    $("kpi-downloads-sub").textContent = isIt
      ? `${f.open_count ?? 0} aperte / ${f.total_count ?? 0} segnalazioni`
      : `${f.open_count ?? 0} open issues / ${f.total_count ?? 0} total`;

    // Weekly Budget Meter & Controls
    const used = Number(b.used_7d || 0);
    const cap = Number(b.limit_7d || settings.weekly_traffic_cap || 1690);
    const pct = cap > 0 ? Math.min(100, Math.round((100 * used) / cap)) : 100;
    const estMonthlyUsd = Math.max(0, ((used * 4.33 - 5000) / 1000) * 10);

    state.trafficPaused = Boolean(settings.traffic_paused);
    const badge = $("traffic-state-badge");
    badge.textContent = state.trafficPaused
      ? isIt
        ? "In pausa"
        : "Paused"
      : isIt
        ? "Attivo"
        : "Live";
    badge.className = `badge ${state.trafficPaused ? "badge-amber" : "badge-green"}`;
    $("toggle-traffic-pause-btn").textContent = state.trafficPaused
      ? isIt
        ? "Riprendi Traffico Live"
        : "Resume Live Traffic"
      : isIt
        ? "Metti in pausa Traffico Live"
        : "Pause Live Traffic";
    $("admin-weekly-cap-input").value = cap;
    $("admin-play-url-input").value = settings.play_internal_url || "";

    $("budget-summary-text").textContent = state.trafficPaused
      ? isIt
        ? "Traffico live in pausa — l'app usa i tempi stimati offline."
        : "Live traffic calls are paused — app uses offline road estimates."
      : isIt
        ? `Spesa mensile stimata Google Routes: ~$${estMonthlyUsd.toFixed(2)} (limite $25/mese).`
        : `Est. monthly Google Routes spend: ~$${estMonthlyUsd.toFixed(2)} (hard cap $25/mo).`;
    const fill = $("budget-bar-fill");
    fill.style.width = `${pct}%`;
    fill.className = `budget-bar-fill ${pct >= 90 ? "danger" : pct >= 70 ? "warn" : ""}`;
    $("budget-used-label").textContent = isIt
      ? `${used.toLocaleString(numLocale)} chiamate (7g)`
      : `${used.toLocaleString(numLocale)} calls (7d)`;
    $("budget-cap-label").textContent = isIt
      ? `limite ${cap.toLocaleString(numLocale)}/sett.`
      : `${cap.toLocaleString(numLocale)} weekly cap`;

    // Version adoption summary + SVG bar chart
    const verPairs = Object.entries(u.version_adoption || {})
      .map(([v, cnt]) => {
        const label = v === "web-only" && isIt ? "solo web" : v;
        return `${label}: ${cnt}`;
      })
      .join(" · ");
    $("version-adoption-text").textContent = verPairs
      ? isIt
        ? `Versioni app — ${verPairs}`
        : `App versions — ${verPairs}`
      : isIt
        ? "Nessuna sessione app attiva."
        : "No active app sessions yet.";
    renderDailyChart(kpis.daily_series || []);
  }

  function renderDailyChart(series) {
    const isIt = state.lang === "it";
    const box = $("daily-chart-box");
    if (!series.length) {
      box.innerHTML = `<p class="muted" style="padding:24px 0;text-align:center">${
        isIt
          ? "Nessun percorso registrato in questo periodo."
          : "No route activity recorded in this window yet."
      }</p>`;
      return;
    }

    // Pad sparse timelines up to at least 7 trailing days so single-day activity renders as a crisp bar chart
    const byDate = new Map(series.map((d) => [d.date, d]));
    let displaySeries = series;
    if (series.length < 7) {
      const lastDate = new Date(`${series[series.length - 1].date}T00:00:00Z`);
      displaySeries = [];
      for (let i = 6; i >= 0; i--) {
        const dt = new Date(lastDate.getTime() - i * 86400000);
        const key = dt.toISOString().slice(0, 10);
        displaySeries.push(byDate.get(key) || { date: key, routes_planned: 0, active_users: 0 });
      }
    }

    const maxVal = Math.max(1, ...displaySeries.map((d) => Number(d.routes_planned || 0)));
    const w = 480;
    const h = 144;
    const padX = 14;
    const baseLineY = h - 24;
    const topY = 20;
    const chartH = baseLineY - topY;
    const slotW = (w - padX * 2) / displaySeries.length;
    const barW = Math.min(34, Math.max(6, Math.floor(slotW * 0.62)));

    const bars = displaySeries
      .map((d, i) => {
        const val = Number(d.routes_planned || 0);
        const bh = val > 0 ? Math.max(6, Math.round((chartH * val) / maxVal)) : 2;
        const x = Math.round(padX + i * slotW + (slotW - barW) / 2);
        const y = baseLineY - bh;
        const tip = isIt
          ? `${escHtml(d.date)}: ${val} percorsi, ${d.active_users || 0} utenti attivi`
          : `${escHtml(d.date)}: ${val} routes, ${d.active_users || 0} active users`;
        const fill = val > 0 ? "#1a73e8" : "#e8eaed";
        const valLabel =
          val > 0 && displaySeries.length <= 14
            ? `<text x="${x + barW / 2}" y="${y - 5}" text-anchor="middle" font-size="10" font-weight="600" fill="#1a73e8">${val}</text>`
            : "";
        return `<g>
          <rect x="${x}" y="${y}" width="${barW}" height="${bh}" rx="4" fill="${fill}" opacity="${val > 0 ? "0.9" : "1"}">
            <title>${tip}</title>
          </rect>
          ${valLabel}
        </g>`;
      })
      .join("");

    const firstDate = escHtml(displaySeries[0].date.slice(5));
    const lastDate = escHtml(displaySeries[displaySeries.length - 1].date.slice(5));
    const maxLabel = isIt ? `${lastDate} (max ${maxVal}/giorno)` : `${lastDate} (max ${maxVal}/day)`;
    box.innerHTML = `<svg viewBox="0 0 ${w} ${h}" style="width:100%;height:auto;display:block">
      <line x1="${padX}" y1="${topY}" x2="${w - padX}" y2="${topY}" stroke="#eef1f5" stroke-width="1" stroke-dasharray="3 3" />
      <line x1="${padX}" y1="${Math.round(topY + chartH / 2)}" x2="${w - padX}" y2="${Math.round(topY + chartH / 2)}" stroke="#eef1f5" stroke-width="1" stroke-dasharray="3 3" />
      <line x1="${padX}" y1="${baseLineY}" x2="${w - padX}" y2="${baseLineY}" stroke="#dfe3e8" stroke-width="1" />
      ${bars}
      <text x="${padX}" y="${h - 6}" font-size="10" fill="#76808d">${firstDate}</text>
      <text x="${w - padX}" y="${h - 6}" text-anchor="end" font-size="10" fill="#76808d">${maxLabel}</text>
    </svg>`;
  }

  function renderAdminInvites(invites) {
    const isIt = state.lang === "it";
    const tbody = $("admin-invites-tbody");
    if (!invites.length) {
      tbody.innerHTML = `<tr><td colspan="3" class="muted">${
        isIt ? "Nessun invito inviato." : "No invites sent yet."
      }</td></tr>`;
      return;
    }
    const statusLabel = (st) => {
      if (!isIt) return st;
      if (st === "accepted") return "accettato";
      if (st === "pending") return "in attesa";
      if (st === "revoked") return "revocato";
      return st;
    };
    tbody.innerHTML = invites
      .slice(0, 40)
      .map((inv) => {
        const st = inv.status || "pending";
        const badgeCls =
          st === "accepted" ? "badge-green" : st === "pending" ? "badge-amber" : "badge-neutral";
        const actions =
          st === "pending"
            ? `<button class="btn btn-secondary btn-xs" data-resend-inv="${escHtml(inv.token_hash)}">${
                isIt ? "Reinvia" : "Resend"
              }</button>
               <button class="btn btn-danger btn-xs" data-revoke-inv="${escHtml(inv.token_hash)}">${
                isIt ? "Revoca" : "Revoke"
              }</button>`
            : `<span class="muted">—</span>`;
        return `<tr>
          <td><strong>${escHtml(inv.email)}</strong></td>
          <td><span class="badge ${badgeCls}">${escHtml(statusLabel(st))}</span></td>
          <td style="white-space:nowrap">${actions}</td>
        </tr>`;
      })
      .join("");
  }

  function renderAdminUsers(users) {
    const isIt = state.lang === "it";
    const tbody = $("admin-users-tbody");
    if (!users.length) {
      tbody.innerHTML = `<tr><td colspan="5" class="muted">${
        isIt ? "Nessun utente registrato." : "No registered users yet."
      }</td></tr>`;
      return;
    }
    tbody.innerHTML = users
      .map((u) => {
        const email = u.email || u._id || "";
        const displayName = u.name || email.split("@")[0] || "—";
        const isOwner = u.role === "admin";
        const active = (u.status || "active") === "active";
        const badgeCls = active ? "badge-green" : "badge-red";
        const statusText = active
          ? isIt
            ? "attivo"
            : "active"
          : isIt
            ? "disabilitato"
            : "disabled";
        const actions = isOwner
          ? `<span class="badge badge-neutral">Admin</span>`
          : `<button class="btn btn-secondary btn-xs" data-toggle-user="${escHtml(email)}" data-next-status="${active ? "disabled" : "active"}">${
              active ? (isIt ? "Disabilita" : "Disable") : isIt ? "Riattiva" : "Enable"
            }</button>
             <button class="btn btn-danger btn-xs" data-delete-user="${escHtml(email)}">${
              isIt ? "Elimina" : "Delete"
            }</button>`;
        return `<tr>
          <td><strong>${escHtml(displayName)}</strong><div class="muted" style="font-size:0.75rem">${escHtml(email)}</div></td>
          <td>${Number(u.route_count_total || 0)}</td>
          <td><span class="mono">${escHtml(u.last_app_version || "web")}</span></td>
          <td><span class="badge ${badgeCls}">${escHtml(statusText)}</span></td>
          <td style="white-space:nowrap">${actions}</td>
        </tr>`;
      })
      .join("");
  }

  function renderAdminFeedback(items) {
    const isIt = state.lang === "it";
    const tbody = $("admin-feedback-tbody");
    if (!items.length) {
      tbody.innerHTML = `<tr><td colspan="5" class="muted">${
        isIt ? "Nessuna segnalazione in questo filtro." : "No reports in this filter."
      }</td></tr>`;
      return;
    }
    const catLabel = (cat) => {
      if (cat === "route_issue") return isIt ? "Percorso" : "Route";
      if (cat === "ztl_error") return "ZTL";
      if (cat === "crash") return isIt ? "Bug app" : "App bug";
      return isIt ? "Altro" : "Other";
    };
    tbody.innerHTML = items
      .map((fb) => {
        const isOpen = (fb.status || "open") === "open";
        const fid = fb.id || fb._id;
        const stLabel = isOpen
          ? isIt
            ? "aperta"
            : "open"
          : isIt
            ? "risolta"
            : "resolved";
        return `<tr>
          <td><span class="badge badge-neutral">${escHtml(catLabel(fb.category))}</span></td>
          <td>${escHtml(fb.message)}<div class="muted" style="font-size:0.75rem">${escHtml(fb.user_email || "")}</div></td>
          <td>${escHtml(fb.corridor_label || "—")}<div class="mono">${escHtml(fb.app_version || "")}</div></td>
          <td><span class="badge ${isOpen ? "badge-amber" : "badge-green"}">${escHtml(stLabel)}</span></td>
          <td>
            <button class="btn btn-secondary btn-xs" data-fb-id="${escHtml(fid)}" data-fb-next="${isOpen ? "resolved" : "open"}">
              ${isOpen ? (isIt ? "Risolvi" : "Resolve") : isIt ? "Riapri" : "Reopen"}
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
          ? state.lang === "it"
            ? `Email di invito inviata a ${res.invite.email}. Puoi anche copiare il link qui sotto:`
            : `Invite email sent to ${res.invite.email}. You can also copy the link below:`
          : state.lang === "it"
            ? `Invito creato per ${res.invite.email} (provider email non configurato — condividi direttamente questo link):`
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
      $("copy-invite-url-btn").textContent = t("copied_btn");
      setTimeout(() => ($("copy-invite-url-btn").textContent = t("copy_btn")), 1500);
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
        showAlert(
          "admin-alert",
          state.lang === "it"
            ? "Link Google Play Internal Testing salvato."
            : "Google Play Internal Testing URL saved.",
          "success"
        );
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
          $("admin-invite-msg").textContent =
            state.lang === "it"
              ? `Nuovo link di invito generato per ${res.invite.email}:`
              : `Fresh invite link generated for ${res.invite.email}:`;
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
          const confirmMsg =
            state.lang === "it" ? `Eliminare l'utente ${deleteUser}?` : `Remove user ${deleteUser}?`;
          if (!window.confirm(confirmMsg)) return;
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

    // Screenshot Lightbox Modal (click any real app screenshot to inspect full-size)
    const lbModal = $("lightbox-modal");
    const lbImg = $("lightbox-img");
    const lbCaption = $("lightbox-caption");
    const closeLightbox = () => {
      if (!lbModal) return;
      lbModal.classList.add("hidden");
      document.body.style.overflow = "";
    };
    document.querySelectorAll("[data-lightbox-src]").forEach((btn) => {
      btn.addEventListener("click", () => {
        if (!lbModal || !lbImg) return;
        const src = btn.getAttribute("data-lightbox-src");
        const capKey = btn.getAttribute("data-lightbox-caption-key");
        const imgEl = btn.querySelector("img");
        lbImg.src = src || "";
        lbImg.alt = imgEl ? imgEl.alt : "Simple Driving screenshot";
        if (lbCaption) {
          const dict = I18N[state.lang] || I18N.en;
          lbCaption.textContent = (capKey && dict[capKey]) || "";
        }
        lbModal.classList.remove("hidden");
        document.body.style.overflow = "hidden";
      });
    });
    if ($("lightbox-close-btn")) {
      $("lightbox-close-btn").addEventListener("click", closeLightbox);
    }
    if (lbModal) {
      lbModal.addEventListener("click", (e) => {
        if (e.target === lbModal) closeLightbox();
      });
    }
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && lbModal && !lbModal.classList.contains("hidden")) {
        closeLightbox();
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
