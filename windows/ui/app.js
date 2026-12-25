"use strict";

const titles = {home: "Главная", servers: "Серверы", routing: "Маршрутизация", traffic: "Логи и домены", settings: "Настройки"};
const modeLabels = {rules: "По правилам", proxy: "Весь трафик через VPN"};
const captureLabels = {local: "Локальный прокси", system: "Системный прокси Windows", tun: "Системный VPN (TUN)"};

let page = "home";
let settingsTab = "all";
let model = {settings: {}};
let current = {};
let editing = null;
let showSource = false;
let trafficTab = "recorded";
let trafficFilter = "";
let expandedRuleGroups = new Set();
let expandedRecBases = new Set();
let selectedRecRules = new Map(); // key -> {kind, value}
let recPaused = false;
let recFrozenList = null;
let hideExistingRec = false;
let rightSearch = "";
let rightFilter = "all";
const toggleDebounceTimers = new Map();
let globeMountRafId = 0;
let pending = false;
const delays = new Map();
const geoCache = new Map(); // host -> {found, country, countryCode, city, lat, lon}
const geoPending = new Set();
const geoQueue = [];
let geoActive = 0;
let geoUiTimer = null;
let userGeo = null;
let userGeoPending = false;
let userGeoAttempted = false;

let userGeoPromise = null;
function ensureUserGeo(force = false, ignoreRunning = false) {
  if (userGeoPending) return userGeoPromise || Promise.resolve(userGeo);
  if (!force && (userGeo || userGeoAttempted)) return Promise.resolve(userGeo);
  if (current.running && !ignoreRunning) return Promise.resolve(userGeo);
  userGeoPending = true;
  userGeoAttempted = true;
  userGeoPromise = api("/api/action", {action: "geoip", value: ""}).then(info => {
    if (info && info.found) {
      userGeo = {
        country: info.country || "",
        countryCode: (info.countryCode || "").toUpperCase(),
        city: info.city || "",
        lat: Number(info.lat),
        lon: Number(info.lon)
      };
      if (page === "home" && !current.running) {
        updateHomeGlobeHUD();
        if (window.RouteGlobe) {
          window.RouteGlobe.update(buildGlobePayload(activeProfileObj(), Boolean(current.running)));
        }
      }
    }
    return userGeo;
  }).catch(() => userGeo).finally(() => {
    userGeoPending = false;
    userGeoPromise = null;
  });
  return userGeoPromise;
}

function scheduleGeoUiRefresh() {
  if (geoUiTimer) return;
  geoUiTimer = setTimeout(() => {
    geoUiTimer = null;
    syncShell();
    renderRightSidebar();
    if (page === "home") updateHomeGlobeHUD();
  }, 120);
}

function pumpGeoQueue() {
  while (geoActive < 2 && geoQueue.length > 0) {
    const h = geoQueue.shift();
    geoActive++;
    api("/api/action", {action: "geoip", value: h}).then(info => {
      geoCache.set(h, info && info.found ? info : {found: false});
      if (info && info.found) scheduleGeoUiRefresh();
    }).catch(() => {
      geoCache.set(h, {found: false});
    }).finally(() => {
      geoPending.delete(h);
      geoActive--;
      pumpGeoQueue();
    });
  }
}

function ensureGeo(host) {
  const h = String(host || "").trim();
  if (!h || geoCache.has(h) || geoPending.has(h)) return;
  geoPending.add(h);
  geoQueue.push(h);
  pumpGeoQueue();
}

function geoForProfile(p) {
  if (!p) return null;
  const host = p.outbound?.server;
  if (host) ensureGeo(host);
  const g = host ? geoCache.get(host) : null;
  return g && g.found ? g : null;
}

async function api(path, payload, timeoutMs, externalSignal) {
  const controller = new AbortController();
  const limit = timeoutMs || (payload ? 20000 : 10000);
  let timedOut = false;
  const timer = setTimeout(() => {
    timedOut = true;
    controller.abort();
  }, limit);
  const onExternalAbort = () => controller.abort();
  if (externalSignal) {
    if (externalSignal.aborted) controller.abort();
    else externalSignal.addEventListener("abort", onExternalAbort, {once: true});
  }
  try {
    const response = await (window.__rpFetch || window.fetch)(path, {
      ...(payload ? {
        method: "POST",
        headers: {"Content-Type": "application/json"},
        body: JSON.stringify(payload)
      } : {}),
      signal: controller.signal
    });
    const raw = await response.text();
    let data = null;
    if (raw) {
      try { data = JSON.parse(raw); } catch { data = null; }
    } else {
      data = {};
    }
    if (!response.ok) {
      const msg = (data && typeof data.error === "string" && data.error)
        || (raw && raw.trim().slice(0, 160))
        || `Запрос не выполнен (HTTP ${response.status})`;
      throw new Error(msg);
    }
    if (data === null) throw new Error("Некорректный ответ приложения");
    return data;
  } catch (err) {
    if (err?.name === "AbortError") {
      if (timedOut) throw new Error("Превышено время ожидания ответа приложения");
      throw err;
    }
    throw err;
  } finally {
    clearTimeout(timer);
    if (externalSignal) externalSignal.removeEventListener("abort", onExternalAbort);
  }
}

function getSpeedUnit() {
  const fromModel = model.settings?.speedUnit;
  if (fromModel === "bytes" || fromModel === "bits") return fromModel;
  try {
    const saved = localStorage.getItem("rp-speed-unit");
    if (saved === "bytes" || saved === "bits") return saved;
  } catch {}
  return "bits";
}
function setSpeedUnit(unit, persist = true) {
  const next = unit === "bytes" ? "bytes" : "bits";
  if (!model.settings) model.settings = {};
  model.settings.speedUnit = next;
  try { localStorage.setItem("rp-speed-unit", next); } catch {}
  if (persist) {
    api("/api/action", {action: "speed-unit", value: next}).catch(() => {});
  }
}

async function updateState() {
  model = await api("/api/state");
  if (Array.isArray(model.settings?.subscriptions)) {
    const validIds = new Set(model.settings.subscriptions.map(s => s.id));
    let pruned = false;
    for (const id of [...collapsedSubs]) {
      if (!validIds.has(id)) {
        collapsedSubs.delete(id);
        pruned = true;
      }
    }
    if (pruned) saveCollapsedSubs();
  }
  if (model.settings?.theme === "dark" || model.settings?.theme === "light") {
    applyTheme(model.settings.theme, false);
  } else {
    applyAppIcon(document.documentElement.dataset.theme === "light" ? "light" : "dark");
  }
  try {
    localStorage.setItem("rp-text-anim", model.settings?.textAnimationOff ? "off" : "on");
  } catch {}
  if (model.settings?.speedUnit === "bytes" || model.settings?.speedUnit === "bits") {
    try { localStorage.setItem("rp-speed-unit", model.settings.speedUnit); } catch {}
  } else {
    const cachedUnit = getSpeedUnit();
    if (model.settings) model.settings.speedUnit = cachedUnit;
  }
  if (page !== "servers") renderRightSidebar();
  render();
}

async function act(payload, message, forceNotify = false) {
  if (pending) throw new Error("Дождитесь завершения текущей операции");
  pending = true;
  $("power-toggle")?.setAttribute("aria-busy", "true");
  try {
    const timeoutMs = (payload?.action === "subscription" || payload?.action === "refresh") ? 45000 : undefined;
    const result = await api("/api/action", payload, timeoutMs);
    if (message) notify(typeof message === "function" ? message(result) : message, false, forceNotify);
    await updateState();
    await pollRuntime();
    return result;
  } finally {
    pending = false;
    $("power-toggle")?.removeAttribute("aria-busy");
  }
}

function run(payload, message, forceNotify = false) {
  return act(payload, message, forceNotify).catch(error => {
    notify(error.message, true);
    render();
  });
}

const POWER_TRANSITION_MS = 300;
let disconnectingUi = false;
let powerConnectingUntil = 0;
let powerConnectingTimer = 0;

function schedulePowerRingSettle() {
  if (powerConnectingTimer) {
    clearTimeout(powerConnectingTimer);
    powerConnectingTimer = 0;
  }
  const remain = powerConnectingUntil - Date.now();
  if (remain > 0) {
    powerConnectingTimer = setTimeout(() => {
      powerConnectingTimer = 0;
      powerConnectingUntil = 0;
      syncShell();
    }, remain + 12);
  }
}

async function toggleConnection() {
  if (disconnectingUi) return;
  const status = current.status || (current.running ? "connected" : "disconnected");
  const isBusyOrOn = status === "connected" || status === "connecting" || Boolean(current.running);
  const profiles = model.settings?.profiles || [];
  if (!isBusyOrOn && profiles.length === 0) {
    notify("Сначала добавьте хотя бы один сервер", true, true);
    return;
  }
  const broken = model.settings?.mode === "rules" && Boolean(model.issues?.length);
  const reduced = typeof window.matchMedia === "function" && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  if (!isBusyOrOn && broken) {
    notify("Не удалось подключиться: " + model.issues[0], true);
    return;
  }
  if (isBusyOrOn) {
    const wasRunning = Boolean(current.running);
    disconnectingUi = true;
    powerConnectingUntil = 0;
    pollGen++;
    if (pollAbortController) {
      pollAbortController.abort();
      pollAbortController = null;
    }
    if (connectingPollTimer) {
      clearTimeout(connectingPollTimer);
      connectingPollTimer = 0;
    }
    try {
      if (wasRunning) {
        // Noticeable amber/orange transitional ring (~300ms) while resolving home location for smooth rollback
        current = {...current, running: true, status: "connecting", statusError: ""};
        syncShell();
        await Promise.all([
          api("/api/action", {action: "disconnect"}),
          userGeo ? Promise.resolve(userGeo) : ensureUserGeo(true, true),
          reduced ? Promise.resolve() : new Promise(resolve => setTimeout(resolve, POWER_TRANSITION_MS))
        ]);
      } else {
        await api("/api/action", {action: "disconnect"});
        if (!userGeo) await ensureUserGeo(true, true);
      }
      current = {...current, running: false, status: "disconnected", statusError: ""};
      syncShell();
      notify("Клиент отключён");
      renderRightSidebar();
      render();
    } catch (err) {
      notify(err.message, true);
    } finally {
      disconnectingUi = false;
    }
    return;
  }
  powerConnectingUntil = reduced ? 0 : (Date.now() + POWER_TRANSITION_MS);
  current = {...current, running: false, status: "connecting", statusError: ""};
  syncShell();
  schedulePowerRingSettle();
  try {
    await api("/api/action", {action: "connect"});
    // Poll quickly while connecting so UI/spinner react instantly
    if (connectingPollTimer) clearTimeout(connectingPollTimer);
    connectingPollTimer = setTimeout(() => {
      connectingPollTimer = 0;
      pollRuntime();
    }, 250);
  } catch (err) {
    powerConnectingUntil = 0;
    current = {...current, running: false, status: "error", statusError: err.message};
    syncShell();
    notify(err.message, true);
  }
}

function syncShell() {
  const s = model.settings || {};
  const running = Boolean(current.running);
  const rawStatus = current.status || (running ? "connected" : "disconnected");
  const holdAmber = powerConnectingUntil > Date.now() && (rawStatus === "connected" || rawStatus === "connecting");
  const status = holdAmber ? "connecting" : rawStatus;
  if (holdAmber) schedulePowerRingSettle();
  const active = activeProfileObj();
  const hasServers = (s.profiles || []).length > 0;
  const powerBtn = $("power-toggle");
  if (powerBtn) {
    powerBtn.disabled = !hasServers && status !== "connected" && status !== "connecting";
    powerBtn.classList.toggle("disconnected", status === "disconnected" || status === "error");
    powerBtn.classList.toggle("connecting", status === "connecting");
    powerBtn.classList.toggle("error", status === "error");
    powerBtn.setAttribute("aria-pressed", String(status === "connected"));
    const titleMap = {
      connected: "Отключить VPN",
      connecting: "Подключение…",
      error: "Ошибка подключения — повторить",
      disconnected: hasServers ? "Подключиться к VPN" : "Сначала добавьте сервер"
    };
    const nextTitle = titleMap[status] || "Подключиться к VPN";
    powerBtn.removeAttribute("title");
    powerBtn.dataset.tooltip = nextTitle;
    powerBtn.setAttribute("aria-label", nextTitle);
    const labelMap = {
      connected: "ПОДКЛЮЧЕНО",
      connecting: "ПОДКЛЮЧЕНИЕ",
      error: "ОШИБКА",
      disconnected: "ОТКЛЮЧЕНО"
    };
    const powerTextEl = $("power-text");
    if (powerTextEl && !(status === "connecting" && powerTextEl.dataset.rpConnectingLoop === "1")) {
      powerTextEl.textContent = labelMap[status] || "ОТКЛЮЧЕНО";
    }
    $("session-timer").textContent = rawStatus === "connected" ? formatDuration(current.startedAt) : "00:00:00";
    $("active-ip").textContent = active?.outbound?.server || "—";
    const proto = active?.outbound?.type ? (active.outbound.type === "socks" ? "SOCKS5" : active.outbound.type.toUpperCase()) : "—";
    $("active-proto").textContent = proto;
  }
  if (window.RouteGlobe) {
    window.RouteGlobe.update(buildGlobePayload(active, running));
  }
  if (page === "home") {
    updateHomeGlobeHUD();
  }
}

let lastRenderedPage = null;
function render() {
  closeSelectMenu();
  const prevPane = $("content")?.querySelector(".scroll-pane");
  const prevScrollTop = (lastRenderedPage === page && prevPane) ? prevPane.scrollTop : 0;
  const prevGroupsScroll = (lastRenderedPage === "routing" && page === "routing")
    ? ($("content")?.querySelector(".rg-groups-scroll")?.scrollTop || 0) : 0;
  lastRenderedPage = page;

  if (globeMountRafId) {
    cancelAnimationFrame(globeMountRafId);
    globeMountRafId = 0;
  }
  if (page !== "home" && window.RouteGlobe) window.RouteGlobe.unmount();
  if (page !== "routing") stopRoutingPulses();
  $("page-title").textContent = titles[page];
  for (const nav of document.querySelectorAll("nav button")) {
    if (nav.dataset.page === page) nav.setAttribute("aria-current","page");
    else nav.removeAttribute("aria-current");
  }
  const toolbar = $("toolbar");
  toolbar.replaceChildren();
  if (page === "servers") {
    const pingAllBtn = button("", () => {
      const all = model.settings?.profiles || [];
      if (!all.length) {
        notify("Нет серверов для проверки", true);
        return;
      }
      pingServerList(all);
    }, "icon");
    pingAllBtn.title = "Пинговать все";
    pingAllBtn.setAttribute("aria-label", "Пинговать все");
    pingAllBtn.append(boltSvgIcon());

    const addServerBtn = button("", addProfile, "primary icon");
    addServerBtn.title = "Добавить сервер";
    addServerBtn.setAttribute("aria-label", "Добавить сервер");
    addServerBtn.append(plusSvgIcon());

    toolbar.append(pingAllBtn, addServerBtn);
  }
  if (page === "routing") {
    const addGroupBtn = button("", () => ruleGroupDialog(null), "primary icon");
    addGroupBtn.title = "Новая группа";
    addGroupBtn.setAttribute("aria-label", "Новая группа");
    addGroupBtn.append(plusSvgIcon());
    toolbar.append(addGroupBtn);
  }
  const view = {home,servers,routing,traffic,settings}[page]();
  if (page === "home" || page === "routing") {
    $("content").replaceChildren(...view);
    if (page === "routing" && prevGroupsScroll > 0) {
      const gs = $("content").querySelector(".rg-groups-scroll");
      if (gs) gs.scrollTop = prevGroupsScroll;
    }
  } else {
    const pane = children(element("div", undefined, "scroll-pane"), ...view);
    $("content").replaceChildren(pane);
    if (prevScrollTop > 0) pane.scrollTop = prevScrollTop;
  }
  syncShell();
}

let connectingPollTimer = 0;
let pollGen = 0;
let pollAbortController = null;
async function pollRuntime() {
  if (disconnectingUi) return;
  if (connectingPollTimer) {
    clearTimeout(connectingPollTimer);
    connectingPollTimer = 0;
  }
  const myGen = ++pollGen;
  if (pollAbortController) pollAbortController.abort();
  const ac = new AbortController();
  pollAbortController = ac;
  try {
    const next = await api(`/api/runtime?view=${encodeURIComponent(page)}&tab=${encodeURIComponent(trafficTab)}`, undefined, undefined, ac.signal);
    if (myGen !== pollGen || disconnectingUi) return;
    const prevStatus = current.status || (current.running ? "connected" : "disconnected");
    const nextStatus = next.status || (next.running ? "connected" : "disconnected");
    const changed = Boolean(current.running) !== Boolean(next.running) || prevStatus !== nextStatus;
    current = next;
    if (!next.running && nextStatus !== "connected" && (prevStatus === "connected" || !userGeo)) {
      ensureUserGeo(true);
    }
    syncShell();
    if (nextStatus === "connecting" && !isUiHidden()) {
      connectingPollTimer = setTimeout(() => {
        connectingPollTimer = 0;
        pollRuntime();
      }, 160);
    }
    if (nextStatus === "error" && prevStatus !== "error" && next.statusError) {
      notify(next.statusError, true);
    } else if (next.ended && changed && !pending && next.logs?.at(-1) !== lastNotified) {
      lastNotified = next.logs?.at(-1);
      notify("Ядро остановилось. Подробности в журнале подключений.",true);
    } else if (nextStatus === "connected" && prevStatus === "connecting") {
      notify("Клиент подключён");
    }
    if (Boolean(prevStatus === "connected") !== Boolean(nextStatus === "connected")) {
      renderRightSidebar();
      render();
    }
    else if (page === "traffic" && $("traffic-body") && !(trafficTab === "recorded" && recPaused)) {
      $("traffic-body").replaceChildren(trafficBody());
    }
    else if (page === "home") {
      const tel = $("home-telemetry");
      if (tel) {
        const vals = tel.querySelectorAll(".metric-value");
        const subs = tel.querySelectorAll(".metric-sub");
        if (vals[0]) vals[0].textContent = formatSpeed(next.running ? downBps : 0);
        if (subs[0]) subs[0].textContent = next.running ? `${bytes(downTotal)} за сессию` : "Нет активной сессии";
        if (vals[1]) vals[1].textContent = formatSpeed(next.running ? upBps : 0);
        if (subs[1]) subs[1].textContent = next.running ? `${bytes(upTotal)} за сессию` : "Нет активной сессии";
      }
    }
  } catch (err) {
    if (err?.name === "AbortError" || myGen !== pollGen) return;
    if ($("side-status")) $("side-status").textContent = "Приложение отключено";
  } finally {
    if (pollAbortController === ac) pollAbortController = null;
  }
}

function applyTheme(theme, persist = false) {
  const isDark = theme === "dark";
  const next = isDark ? "dark" : "light";
  document.documentElement.dataset.theme = next;
  applyAppIcon(next);
  const btn = $("theme-toggle");
  if (btn) {
    btn.replaceChildren(themeSvgIcon(isDark));
    btn.removeAttribute("title");
    btn.dataset.tooltip = isDark ? "Светлая тема" : "Тёмная тема";
  }
  try { localStorage.setItem("rp-theme", next); } catch {}
  if (window.RouteGlobe && typeof window.RouteGlobe.redraw === "function") {
    window.RouteGlobe.redraw();
  }
  if (persist) {
    api("/api/action", {action: "theme", value: next}).catch(() => {});
  }
}
applyTheme(document.documentElement.dataset.theme || (() => { try { return localStorage.getItem("rp-theme") || "dark"; } catch { return "dark"; } })(), false);
$("theme-toggle")?.addEventListener("click", () => {
  applyTheme(document.documentElement.dataset.theme === "dark" ? "light" : "dark", true);
  if (page === "routing") render();
});

$("power-toggle")?.addEventListener("click", toggleConnection);
let resizeSaveTimer = null;
window.addEventListener("resize", () => {
  clearTimeout(resizeSaveTimer);
  resizeSaveTimer = setTimeout(() => {
    const dpr = window.devicePixelRatio || 1;
    const w = Math.round((window.outerWidth || window.innerWidth) * dpr);
    const h = Math.round((window.outerHeight || window.innerHeight) * dpr);
    if (w >= 640 && h >= 480) {
      api("/api/action", {action: "window-size", width: w, height: h}).catch(() => {});
    }
  }, 500);
});

for (const nav of document.querySelectorAll("nav button")) {
  nav.addEventListener("click",() => {
    goTo(nav.dataset.page);
  });
}

let availableUpdate = null;
async function checkUpdatesSilent() {
  try {
    const info = await api("/api/action", {action: "check-update"}, 12000);
    if (info?.available) {
      availableUpdate = info;
      notify(`Доступно обновление Rift v${info.latestVersion} (откройте Настройки → Обновить)`, false, true);
      const header = document.querySelector(".page-header");
      if (header && !$("header-update-pill")) {
        const pill = button(`Доступна v${info.latestVersion}`, () => goTo("settings"), "primary");
        pill.id = "header-update-pill";
        pill.style.height = "30px";
        pill.style.fontSize = "12px";
        header.append(pill);
      }
      if (page === "settings") render();
    }
  } catch {}
}

$("app-version-pill")?.addEventListener("click", () => {
  api("/api/action", {action: "open-github"}).catch(() => {});
});
setTimeout(checkUpdatesSilent, 4000);

let initialAutoPingDone = false;
async function autoPingUnmeasured() {
  const profiles = (model.settings?.profiles || []).filter(p => !delays.has(p.id));
  if (!profiles.length) return;
  await pingServerList(profiles);
}

const isUiHidden = () => Boolean(document.hidden || window.__rpWindowHidden);

// Auto-refresh active server latency every 15s while connected and visible
let autoPingInFlight = false;
setInterval(async () => {
  if (!current.running || isUiHidden() || pending || autoPingInFlight) return;
  const active = activeProfileObj();
  if (!active) return;
  autoPingInFlight = true;
  try {
    await pingProfile(active, null);
    const el = $("home-ping-val");
    if (el && current.running) {
      const fresh = delays.get(active.id);
      el.textContent = fresh ? (fresh === "ошибка" ? "Ошибка" : fresh) : "—";
    }
    if (window.RouteGlobe) window.RouteGlobe.update(buildGlobePayload(active, true));
  } finally {
    autoPingInFlight = false;
  }
}, 15000);

(async () => {
  try {
    await updateState();
    await pollRuntime();
    if (!initialAutoPingDone) {
      initialAutoPingDone = true;
      setTimeout(autoPingUnmeasured, 1000);
    }
    async function refresh() {
      if (!pending && !isUiHidden()) await pollRuntime();
      setTimeout(refresh, current.status === "connecting" ? 300 : 2000);
    }
    const onWake = () => {
      if (!isUiHidden() && !pending) pollRuntime();
    };
    document.addEventListener("visibilitychange", onWake);
    document.addEventListener("rp-visibility", onWake);
    setTimeout(refresh, 2000);
  } catch (error) {
    notify(error.message,true);
  }
})();

