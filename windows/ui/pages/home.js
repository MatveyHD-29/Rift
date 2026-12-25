"use strict";

function updateHomeGlobeHUD() {
  const running = Boolean(current.running);
  const fallbackActive = running && Boolean(current.fallbackActive);
  let active = activeProfileObj();
  if (fallbackActive && current.activeNodeTag && current.activeNodeTag.startsWith("node-")) {
    const fbId = current.activeNodeTag.slice(5);
    const fbProf = (model.settings?.profiles || []).find(p => p.id === fbId);
    if (fbProf) active = fbProf;
  }
  const geo = geoForProfile(active);
  if (!running) ensureUserGeo();
  const coordsEl = $("home-globe-coords");
  const pillEl = $("home-node-pill");
  const badgeTextEl = document.querySelector(".globe-badge span:last-child");
  if (badgeTextEl) {
    badgeTextEl.textContent = running
      ? (fallbackActive ? "Туннель активен · Запасной" : "Туннель активен")
      : (userGeo?.country ? `Отключено · ${userGeo.country}` : "Отключено");
  }
  if (coordsEl) {
    if (running) {
      const c = geo ? {lat: geo.lat, lon: geo.lon} : (window.RouteGlobe ? window.RouteGlobe.coordsForName(active?.name) : {lat: 50.11, lon: 14.43});
      coordsEl.textContent = formatCoords(c.lat, c.lon);
    } else if (userGeo && Number.isFinite(userGeo.lat) && Number.isFinite(userGeo.lon)) {
      coordsEl.textContent = formatCoords(userGeo.lat, userGeo.lon);
    } else {
      coordsEl.textContent = "—";
    }
  }
  if (pillEl) {
    if (running && active) {
      const flag = window.RouteGlobe ? window.RouteGlobe.countryFlag(geo?.countryCode) : "🌐";
      const proto = active.outbound?.type === "socks" ? "SOCKS5" : (active.outbound?.type || "").toUpperCase();
      const loc = geo ? [geo.city, geo.country].filter(Boolean).join(", ") : (active.outbound?.server || "");
      pillEl.replaceChildren(
        element("span", flag),
        element("strong", active.name),
        element("span", `${loc} · ${proto}`, "small")
      );
    } else if (userGeo && userGeo.country) {
      const uFlag = window.RouteGlobe ? window.RouteGlobe.countryFlag(userGeo.countryCode) : "🌐";
      const subParts = [userGeo.city, active ? `Выбран: ${active.name}` : "Без VPN"].filter(Boolean);
      pillEl.replaceChildren(
        element("span", uFlag),
        element("strong", userGeo.country),
        element("span", subParts.join(" · "), "small")
      );
    } else {
      pillEl.replaceChildren(
        element("span", "🌐"),
        element("strong", "Без VPN"),
        element("span", active ? `Выбран: ${active.name}` : "Подключитесь к серверу", "small")
      );
    }
  }
}

function buildGlobePayload(active, running) {
  const activeGeo = geoForProfile(active);
  const profiles = model.settings?.profiles || [];
  const activeId = active?.id || "";

  // Group all profiles by country/location for disconnected overview (pick best ping per location)
  const grouped = new Map();
  for (const p of profiles) {
    const g = geoForProfile(p);
    const hint = window.RouteGlobe ? window.RouteGlobe.coordsForName(p.name) : {lat: 50.11, lon: 10.5, code: "", country: ""};
    const lat = typeof g?.lat === "number" ? g.lat : hint.lat;
    const lon = typeof g?.lon === "number" ? g.lon : hint.lon;
    const code = (g?.countryCode || hint.code || "").toUpperCase();
    const country = g?.country || hint.country || "";
    const key = code || `${Math.round(lat / 2)}_${Math.round(lon / 2)}`;
    const rawDelay = delays.get(p.id);
    const pingMs = rawDelay && rawDelay !== "ошибка" ? parseInt(rawDelay, 10) : 0;
    const isSel = p.id === activeId;
    const prev = grouped.get(key);
    const better = !prev ||
      (isSel && !prev.selected) ||
      (!prev.selected && pingMs > 0 && (prev.pingMs <= 0 || pingMs < prev.pingMs));
    if (better) {
      grouped.set(key, {
        profileId: p.id,
        code: code || p.name.slice(0, 3).toUpperCase(),
        country,
        label: p.name,
        lat,
        lon,
        pingMs,
        pingText: pingMs > 0 ? `${pingMs} мс` : "",
        selected: isSel || Boolean(prev?.selected)
      });
    }
  }

  // Secondary active servers bound to enabled rule groups when connected
  const secondaryNodes = [];
  if (running && model.settings?.mode === "rules") {
    const seen = new Set([activeId]);
    for (const grp of (model.ruleGroups || [])) {
      if (!grp.enabled) continue;
      const pol = (grp.policy || "").trim();
      if (!pol || ["DIRECT", "PROXY", "REJECT", "REJECT-DROP"].includes(pol.toUpperCase())) continue;
      const target = profiles.find(p => p.id === pol || p.name === pol);
      if (!target || seen.has(target.id)) continue;
      seen.add(target.id);
      const tg = geoForProfile(target);
      const th = window.RouteGlobe ? window.RouteGlobe.coordsForName(target.name) : {lat: 50.11, lon: 10.5, code: "", country: ""};
      secondaryNodes.push({
        label: target.name,
        country: tg?.country || th.country || target.name,
        countryCode: (tg?.countryCode || th.code || "").toUpperCase(),
        lat: typeof tg?.lat === "number" ? tg.lat : th.lat,
        lon: typeof tg?.lon === "number" ? tg.lon : th.lon
      });
    }
  }

  const activeRawDelay = active ? delays.get(active.id) : null;
  const activePingMs = activeRawDelay && activeRawDelay !== "ошибка" ? parseInt(activeRawDelay, 10) : 0;

  return {
    connected: running,
    label: active?.name || "Rift",
    country: activeGeo?.country,
    countryCode: activeGeo?.countryCode,
    lat: activeGeo?.lat,
    lon: activeGeo?.lon,
    pingMs: Number.isFinite(activePingMs) && activePingMs > 0 ? activePingMs : 0,
    homeLocation: userGeo,
    idleNodes: [...grouped.values()],
    secondaryNodes
  };
}

function home() {
  const s = model.settings;
  const profiles = s.profiles || [];
  const selected = activeProfileObj();
  const running = Boolean(current.running);
  const broken = s.mode === "rules" && Boolean(model.issues?.length);
  const proto = selected?.outbound?.type ? (selected.outbound.type === "socks" ? "SOCKS5" : selected.outbound.type.toUpperCase()) : "—";
  const activeGeo = geoForProfile(selected);
  const coords = activeGeo ? {lat: activeGeo.lat, lon: activeGeo.lon} : (window.RouteGlobe ? window.RouteGlobe.coordsForName(selected?.name) : {lat: 50.11, lon: 14.43});
  const flag = window.RouteGlobe ? window.RouteGlobe.countryFlag(activeGeo?.countryCode) : "🌐";
  const locText = activeGeo ? [activeGeo.city, activeGeo.country].filter(Boolean).join(", ") : (selected?.outbound?.server || "");

  if (!running) ensureUserGeo();
  // 1. Dotted Globe Hero Panel (clean HUD, no duplicate connect button)
  const globePanel = element("section", undefined, "globe-panel");
  const canvas = element("canvas", undefined, "globe-canvas");
  const badge = children(element("div", undefined, "globe-badge" + (running ? "" : " disconnected")),
    element("span", undefined, "globe-badge-dot"),
    element("span", running ? "Туннель активен" : (userGeo?.country ? `Отключено · ${userGeo.country}` : "Отключено")));
  const coordsText = running
    ? formatCoords(coords.lat, coords.lon)
    : (userGeo && Number.isFinite(userGeo.lat) && Number.isFinite(userGeo.lon) ? formatCoords(userGeo.lat, userGeo.lon) : "—");
  const coordsPill = element("div", coordsText, "globe-coords");
  coordsPill.id = "home-globe-coords";
  const hudTop = children(element("div", undefined, "globe-hud-top"), badge, coordsPill);

  const nodePill = running
    ? children(element("div", undefined, "node-pill node-pill-btn"),
        element("span", flag),
        element("strong", selected?.name || "Сервер не выбран"),
        element("span", selected ? `${locText} · ${proto}` : "Нажмите, чтобы добавить сервер", "small"))
    : (userGeo && userGeo.country
      ? children(element("div", undefined, "node-pill node-pill-btn"),
          element("span", window.RouteGlobe ? window.RouteGlobe.countryFlag(userGeo.countryCode) : "🌐"),
          element("strong", userGeo.country),
          element("span", [userGeo.city, selected ? `Выбран: ${selected.name}` : "Без VPN"].filter(Boolean).join(" · "), "small"))
      : children(element("div", undefined, "node-pill node-pill-btn"),
          element("span", "🌐"),
          element("strong", "Без VPN"),
          element("span", selected ? `Выбран: ${selected.name}` : "Подключитесь к серверу", "small")));
  nodePill.id = "home-node-pill";
  nodePill.setAttribute("role", "button");
  nodePill.setAttribute("tabindex", "0");
  nodePill.title = "Открыть раздел «Серверы»";
  nodePill.addEventListener("click", () => goTo("servers"));
  nodePill.addEventListener("keydown", e => {
    if (e.key === "Enter" || e.key === " ") {
      e.preventDefault();
      goTo("servers");
    }
  });
  const hudBottom = children(element("div", undefined, "globe-hud-bottom"), nodePill);
  globePanel.append(canvas, hudTop, hudBottom);
  if (window.RouteGlobe) {
    if (globeMountRafId) cancelAnimationFrame(globeMountRafId);
    globeMountRafId = requestAnimationFrame(() => {
      globeMountRafId = 0;
      if (page === "home" && canvas.isConnected && globePanel.isConnected) {
        window.RouteGlobe.mount(canvas, globePanel, buildGlobePayload(selected, running));
      }
    });
  }

  // 2. Live Telemetry Grid (Download, Upload, Active Server Ping)
  const downBps = running ? Number(current.downBps || 0) : 0;
  const upBps = running ? Number(current.upBps || 0) : 0;
  const downTotal = Number(current.downTotal ?? current.connections?.downloadTotal ?? 0);
  const upTotal = Number(current.upTotal ?? current.connections?.uploadTotal ?? 0);
  const downCard = children(element("div", undefined, "metric-card"),
    element("div", "Загрузка", "metric-head"),
    element("div", formatSpeed(running ? downBps : 0), "metric-value"),
    element("div", running ? `${bytes(downTotal)} за сессию` : "Нет активной сессии", "metric-sub"));
  const upCard = children(element("div", undefined, "metric-card"),
    element("div", "Отдача", "metric-head"),
    element("div", formatSpeed(running ? upBps : 0), "metric-value"),
    element("div", running ? `${bytes(upTotal)} за сессию` : "Нет активной сессии", "metric-sub"));

  const activePing = running && selected ? delays.get(selected.id) : null;
  const pingValEl = element("div",
    running ? (activePing ? (activePing === "ошибка" ? "Ошибка" : activePing) : "—") : "—",
    "metric-value");
  pingValEl.id = "home-ping-val";
  const pingSubEl = element("div",
    !selected ? "Сервер не выбран" : (running ? "Автозамер каждые 15 с" : "Подключитесь для замера"),
    "metric-sub");
  const pingCard = children(element("div", undefined, "metric-card metric-card-btn"),
    element("div", "Задержка", "metric-head"),
    pingValEl,
    pingSubEl);
  pingCard.title = running ? "Измерить пинг активного сервера" : "Подключитесь к VPN для замера задержки";
  pingCard.addEventListener("click", async () => {
    if (!current.running) {
      notify("Сначала подключитесь к VPN", true);
      return;
    }
    if (!selected) return;
    pingValEl.textContent = "…";
    await pingProfile(selected, pingValEl);
    const fresh = delays.get(selected.id);
    if (fresh && fresh !== "…") pingValEl.textContent = fresh === "ошибка" ? "Ошибка" : fresh;
  });
  const telemetry = children(element("section", undefined, "telemetry-grid"), downCard, upCard, pingCard);
  telemetry.id = "home-telemetry";

  // 3. Compact Mode Bar (zero scroll, clean selectors only)
  const mode = select(modeLabels, s.mode, value => run({action: "mode", value}));
  const capture = select(captureLabels, s.capture, value => run({action: "listen", value}));
  for (const field of [mode, capture]) field.disabled = running || !field.options.length;
  const modeBar = children(element("section", undefined, "home-mode-bar"),
    mode,
    capture);

  const issues = broken ? panel("Маршрутизация требует настройки",
    element("p", "Подключение приостановлено: часть правил нельзя применить.", "muted"),
    element("div", model.issues.slice(0, 2).join("\n"), "issues"),
    button("Открыть маршрутизацию", () => goTo("routing"))) : null;

  return [globePanel, telemetry, ...(issues ? [issues] : []), modeBar];
}
