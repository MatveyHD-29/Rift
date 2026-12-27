"use strict";

const collapsedSubs = new Set((() => {
  try {
    const parsed = JSON.parse(localStorage.getItem("rp-collapsed-subs") || "[]");
    return Array.isArray(parsed) ? parsed : [];
  } catch { return []; }
})());
function saveCollapsedSubs() {
  try { localStorage.setItem("rp-collapsed-subs", JSON.stringify([...collapsedSubs])); } catch {}
}
const SUB_SCAN_MS = 220;
const SUB_SETTLE_MS = 140;
const SUB_STAGGER_CAP = 8;
const SUB_STAGGER_STEP_MS = 16;
const SUB_SOFT_STEP_MS = 12;
const SUB_FX_CLEANUP_MS = SUB_STAGGER_CAP * SUB_STAGGER_STEP_MS + 200;
const SUB_REFRESH_FAILSAFE_MS = 25000;
let subRefreshSeq = 0;
const refreshingSubs = new Set();
const subRefreshIds = new Map();
const subSectionEls = new Map();
const subRefreshBtns = new Map();
const subActiveCardEls = new Map();
const subCleanTimers = new Map();
const pendingSubFx = new Map();
const expandingSubs = new Set();

function prefersReducedMotion() {
  return Boolean(
    typeof window.matchMedia === "function" &&
    window.matchMedia("(prefers-reduced-motion: reduce)").matches
  );
}
function subProfileSig(p) {
  const geo = geoForProfile(p);
  return [
    p.name || "",
    p.outbound?.type || "",
    p.outbound?.server || "",
    p.outbound?.server_port || "",
    geo?.country || "",
    geo?.city || "",
    delays.get(p.id) || ""
  ].join("|");
}
function snapshotSubProfiles(subId) {
  const map = new Map();
  const list = model.settings?.profiles || [];
  for (const p of list) {
    if (p.source === subId) map.set(p.id, subProfileSig(p));
  }
  return map;
}
function pickVisibleSubCards(cards, listEl) {
  if (!cards.length) return [];
  const winH = typeof window !== "undefined" && typeof window.innerHeight === "number" ? window.innerHeight : 900;
  let boundTop = 0;
  let boundBottom = winH;
  const scrollEl = (listEl && typeof listEl.closest === "function" && listEl.closest(".scroll-pane")) || listEl;
  if (scrollEl && typeof scrollEl.getBoundingClientRect === "function") {
    const lr = scrollEl.getBoundingClientRect();
    if (lr && lr.height > 0) {
      boundTop = Math.max(0, lr.top - 24);
      boundBottom = Math.min(winH, lr.bottom + 24);
    }
  }
  const visible = [];
  let hasMeasured = false;
  for (const card of cards) {
    if (typeof card.getBoundingClientRect !== "function") break;
    const r = card.getBoundingClientRect();
    if (!r || r.height <= 0) continue;
    hasMeasured = true;
    if (r.bottom >= boundTop && r.top <= boundBottom) {
      visible.push(card);
      if (visible.length >= SUB_STAGGER_CAP) break;
    }
  }
  if (visible.length) return visible;
  return hasMeasured ? [] : cards.slice(0, SUB_STAGGER_CAP);
}
function stripGlitchAttrs(card) {
  if (!card) return;
  card.removeAttribute("data-sub-refreshing");
  card.classList.remove("is-glitching", "is-sub-refreshing");
  card.style.removeProperty("--rift-delay");
}
function setSubRefreshingDom(subId, active, opts = {}) {
  const sec = subSectionEls.get(subId);
  const btn = subRefreshBtns.get(subId);
  const listEl = $("server-list");
  if (active) {
    const prevClean = subCleanTimers.get(subId);
    if (prevClean) {
      clearTimeout(prevClean);
      subCleanTimers.delete(subId);
    }
    if (btn && btn.isConnected) btn.classList.add("is-refreshing");
    if (prefersReducedMotion()) return;
    if (sec && sec.isConnected) {
      window.RouteEffects?.markSubSectionManaged?.(sec);
      const cards = Array.from(sec.querySelectorAll(".server-item.from-sub"));
      const targets = pickVisibleSubCards(cards, listEl);
      const targetSet = new Set(targets);
      const tracked = [];
      let glitchIdx = 0;
      for (let i = 0; i < cards.length; i++) {
        const card = cards[i];
        const isTarget = targetSet.has(card);
        if (isTarget) {
          card.setAttribute("data-sub-refreshing", "true");
          card.classList.add("is-glitching", "is-sub-refreshing");
          card.style.setProperty("--rift-delay", `${(glitchIdx % 4) * 55}ms`);
          glitchIdx++;
          tracked.push(card);
        } else if (i < 24) {
          card.setAttribute("data-sub-refreshing", "true");
          tracked.push(card);
        }
      }
      subActiveCardEls.set(subId, tracked);
    }
  } else {
    if (btn) btn.classList.remove("is-refreshing");
    const settleCards = [];
    const seen = new Set();
    const prevCards = subActiveCardEls.get(subId) || [];
    for (const card of prevCards) {
      if (card.classList.contains("is-glitching")) {
        seen.add(card);
        settleCards.push(card);
      }
      stripGlitchAttrs(card);
    }
    subActiveCardEls.delete(subId);
    const sweepRoot = sec && sec.isConnected ? sec : (refreshingSubs.size === 0 ? listEl : sec);
    if (sweepRoot) {
      for (const card of sweepRoot.querySelectorAll(".server-item.from-sub[data-sub-refreshing], .server-item.from-sub.is-glitching, .server-item.from-sub.is-sub-refreshing")) {
        if (card.classList.contains("is-glitching") && !seen.has(card) && settleCards.length < SUB_STAGGER_CAP) {
          seen.add(card);
          settleCards.push(card);
        }
        stripGlitchAttrs(card);
      }
    }
    if (opts.settle && !prefersReducedMotion() && sec && sec.isConnected) {
      window.RouteEffects?.markSubSectionManaged?.(sec);
      const targets = settleCards.filter(c => c.isConnected).slice(0, SUB_STAGGER_CAP);
      const finalTargets = targets.length
        ? targets
        : pickVisibleSubCards(Array.from(sec.querySelectorAll(".server-item.from-sub")), listEl);
      if (finalTargets.length) {
        void sec.offsetWidth;
        for (let i = 0; i < finalTargets.length; i++) {
          const card = finalTargets[i];
          card.style.setProperty("--rift-delay", `${i * SUB_SOFT_STEP_MS}ms`);
          card.classList.add("rift-settle");
        }
        scheduleSubFxCleanup(subId, sec, finalTargets.length * SUB_SOFT_STEP_MS + SUB_SETTLE_MS + 35);
      }
    }
  }
}
function clearSubFxClasses(sec) {
  if (!sec) return;
  const items = sec.querySelectorAll(".server-item.from-sub");
  for (const el of items) {
    el.removeAttribute("data-sub-refreshing");
    el.classList.remove("is-glitching", "is-sub-refreshing", "rift-settle", "rift-new", "rift-updated", "rift-soft", "rift-expand");
    el.style.removeProperty("--rift-delay");
  }
}
function scheduleSubFxCleanup(subId, sec, waitMs) {
  const prevTimer = subCleanTimers.get(subId);
  if (prevTimer) clearTimeout(prevTimer);
  const timer = setTimeout(() => {
    subCleanTimers.delete(subId);
    clearSubFxClasses(sec);
  }, waitMs);
  subCleanTimers.set(subId, timer);
}
function pruneStaleSubRefs(subs) {
  const validIds = new Set((subs || []).map(s => s.id));
  for (const id of subSectionEls.keys()) {
    if (!validIds.has(id)) subSectionEls.delete(id);
  }
  for (const id of subRefreshBtns.keys()) {
    if (!validIds.has(id)) subRefreshBtns.delete(id);
  }
  for (const id of subActiveCardEls.keys()) {
    if (!validIds.has(id)) subActiveCardEls.delete(id);
  }
  for (const [id, timer] of subCleanTimers.entries()) {
    if (!validIds.has(id)) {
      clearTimeout(timer);
      subCleanTimers.delete(id);
    }
  }
  for (const id of subRefreshIds.keys()) {
    if (!validIds.has(id) && !refreshingSubs.has(id)) subRefreshIds.delete(id);
  }
}
async function refreshSubscription(sub) {
  if (!sub || pending || refreshingSubs.has(sub.id)) return;
  const refreshId = ++subRefreshSeq;
  subRefreshIds.set(sub.id, refreshId);
  const prevMap = snapshotSubProfiles(sub.id);
  const reduced = prefersReducedMotion();
  const scanStart = performance.now();
  let scanTimer = null;
  let failsafeTimer = null;
  let settled = false;

  const isCurrentRefresh = () => subRefreshIds.get(sub.id) === refreshId;

  pending = true;
  refreshingSubs.add(sub.id);
  $("power-toggle")?.setAttribute("aria-busy", "true");
  setSubRefreshingDom(sub.id, true);

  failsafeTimer = setTimeout(() => {
    failsafeTimer = null;
    if (!isCurrentRefresh()) return;
    pendingSubFx.delete(sub.id);
    refreshingSubs.delete(sub.id);
    setSubRefreshingDom(sub.id, false, { settle: false });
  }, SUB_REFRESH_FAILSAFE_MS);

  try {
    const result = await api("/api/action", {action: "refresh", id: sub.id});
    if (!isCurrentRefresh()) return;
    if (!reduced) {
      const remaining = Math.max(0, SUB_SCAN_MS - (performance.now() - scanStart));
      if (remaining > 0) {
        await new Promise(resolve => {
          scanTimer = setTimeout(() => { scanTimer = null; resolve(); }, remaining);
        });
      }
    }
    if (!isCurrentRefresh()) return;
    notify(`Подписка «${result.name || sub.name}» обновлена · серверов: ${result.count ?? 0}`, false, true);
    if (!reduced) {
      pendingSubFx.set(sub.id, { prevMap, refreshId });
    }
    refreshingSubs.delete(sub.id);
    await updateState();
    settled = true;
    await pollRuntime();
  } catch (error) {
    notify(error.message, true);
    render();
  } finally {
    if (scanTimer) { clearTimeout(scanTimer); scanTimer = null; }
    if (failsafeTimer) { clearTimeout(failsafeTimer); failsafeTimer = null; }
    refreshingSubs.delete(sub.id);
    if (isCurrentRefresh()) {
      pendingSubFx.delete(sub.id);
      setSubRefreshingDom(sub.id, false, { settle: !reduced && !settled });
    }
    pending = false;
    $("power-toggle")?.removeAttribute("aria-busy");
  }
}

function detectSmartImport(raw) {
  const text = (raw || "").trim();
  if (!text) return {kind: "empty", label: "Вставьте ссылку подписки, прокси или JSON"};
  if (text.startsWith("{") || text.startsWith("[")) {
    return {kind: "json", label: "Распознано: JSON-конфиг sing-box"};
  }
  const lines = text.split(/\r?\n/).map(s => s.trim()).filter(Boolean);
  if (lines.length === 1 && /^https?:\/\//i.test(lines[0]) && !lines[0].includes("@")) {
    return {kind: "subscription", label: "Распознано: Подписка (название и серверы подтянутся автоматически)"};
  }
  const protoRe = /^(naive\+https|naive\+quic|naive|vless|vmess|trojan|ss|shadowsocks|hy2|hysteria2|tuic|anytls|socks5|socks|http|https|wg|wireguard):\/\//i;
  const protoLines = lines.filter(l => protoRe.test(l));
  if (protoLines.length > 0) {
    return {kind: "links", count: protoLines.length, label: `Распознано: ${pluralRu(protoLines.length, "сервер", "сервера", "серверов")}`};
  }
  return {kind: "links", count: lines.length, label: "Будет разобрано как список серверов или base64"};
}

async function readNativeClipboard() {
  try {
    const res = await api("/api/action", {action: "read-clipboard"}, 3000);
    if (res && typeof res.text === "string" && res.text.trim()) {
      return res.text.trim();
    }
  } catch {}
  try {
    const t = await navigator.clipboard.readText();
    if (t && t.trim()) return t.trim();
  } catch {}
  return "";
}

function addProfile() {
  let manualMode = false;
  let manualSubmit = null;
  const content = element("div", undefined, "smart-import-wrap");

  const ta = element("textarea", undefined, "smart-import-input");
  ta.rows = 5;
  ta.placeholder = "https://… (подписка)\nnaive+https://… · vless://… · hy2://…\nили JSON-конфиг sing-box";

  const badge = element("div", "Вставьте ссылку подписки, прокси или JSON", "smart-import-badge");
  const subNameInput = input("text", "Возьмётся с сервера (необязательно)");
  const subNameWrap = children(element("label", undefined, "dialog-field"), element("span", "Название подписки"), subNameInput);
  subNameWrap.hidden = true;

  const updateDetection = () => {
    const info = detectSmartImport(ta.value);
    badge.textContent = info.label;
    badge.className = "smart-import-badge" + (info.kind !== "empty" ? " detected" : "");
    subNameWrap.hidden = info.kind !== "subscription";
  };
  ta.addEventListener("input", updateDetection);

  const pasteBtn = button("Вставить из буфера обмена", async () => {
    const clip = await readNativeClipboard();
    if (!clip) {
      notify("Буфер обмена пуст", true, true);
      return;
    }
    ta.value = clip;
    updateDetection();
    const info = detectSmartImport(clip);
    notify(info.label, false, true);
  });
  pasteBtn.style.width = "100%";

  const modeSwitchBtn = button("Настроить сервер вручную", () => {
    manualMode = !manualMode;
    renderMode();
  }, "smart-import-toggle");

  function renderMode() {
    if (manualMode) {
      modeSwitchBtn.textContent = "← Быстрый импорт по ссылке / JSON";
      const manualBox = element("div");
      manualSubmit = serverForm(manualBox);
      content.replaceChildren(manualBox, modeSwitchBtn);
    } else {
      modeSwitchBtn.textContent = "Настроить сервер вручную";
      manualSubmit = null;
      content.replaceChildren(pasteBtn, ta, badge, subNameWrap, modeSwitchBtn);
      updateDetection();
    }
  }

  renderMode();
  dialog("Добавить серверы", [], () => {
    if (manualMode && manualSubmit) return manualSubmit();
    const raw = ta.value.trim();
    if (!raw) throw new Error("Вставьте ссылку подписки, конфиг или JSON");
    const info = detectSmartImport(raw);
    if (info.kind === "subscription") {
      return act({action: "subscription", name: subNameInput.value.trim(), value: raw},
        res => `Подписка «${res.name || "Подписка"}» добавлена · серверов: ${res.count ?? 0}`);
    }
    return act({action: "profiles", text: raw}, result =>
      `Добавлено: ${result.imported}. Пропущено: ${result.rejected}.`);
  }, "Добавить");
  $("modal-fields").replaceChildren(content);
}

function renameServerDialog(p) {
  const nameInput = input("text", "Название сервера", p.name);
  const fields = [["Новое название", nameInput]];
  if (p.customName && p.originalName) {
    const resetRow = children(element("div", undefined, "setting"),
      element("small", `Исходное: ${p.originalName}`, "muted"),
      button("Сбросить название", async () => {
        $("modal").close();
        await run({action: "reset-profile-name", id: p.id}, "Название сброшено к исходному", true);
      }));
    fields.push(["Подписка", resetRow]);
  }
  dialog("Переименовать сервер", fields, () =>
    act({action: "rename-profile", id: p.id, name: nameInput.value.trim()}, "Сервер переименован", true));
}

function renameSubscriptionDialog(sub) {
  const nameInput = input("text", "Название подписки", sub.name);
  dialog("Переименовать подписку", [["Новое название", nameInput]], () =>
    act({action: "rename-subscription", id: sub.id, name: nameInput.value.trim()}, "Подписка переименована"));
}

const pingAnims = new Map(); // profileId -> { timer, raf }
const PING_SPINNER_FRAMES = ["⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏"];
const PING_REVEAL_GLYPHS = "·:/_-01aceox";

function findPingBadge(profileId) {
  if (!profileId) return null;
  const escaped = typeof CSS !== "undefined" && typeof CSS.escape === "function"
    ? CSS.escape(profileId)
    : String(profileId).replace(/["\\]/g, "\\$&");
  return document.querySelector('[data-ping-id="' + escaped + '"]');
}

function getPingTone(label) {
  if (!label || label === "пинг" || label === "…") return "";
  if (label === "ошибка") return "bad";
  const match = String(label).match(/(\d+)/);
  if (!match) return "";
  const ms = Number(match[1]);
  if (!Number.isFinite(ms)) return "";
  if (ms < 80) return "good";
  if (ms <= 160) return "warn";
  return "bad";
}

function applyPingTone(el, label) {
  if (!el || !el.classList || !el.classList.contains("server-ping")) return;
  el.classList.remove("ping-good", "ping-warn", "ping-bad", "err");
  const tone = getPingTone(label);
  if (tone === "good") el.classList.add("ping-good");
  else if (tone === "warn") el.classList.add("ping-warn");
  else if (tone === "bad") el.classList.add("ping-bad");
  if (label === "ошибка") el.classList.add("err");
}

function stopPingAnim(profileId) {
  const prev = pingAnims.get(profileId);
  if (!prev) return;
  if (prev.timer) clearInterval(prev.timer);
  if (prev.raf) cancelAnimationFrame(prev.raf);
  if (prev.badge && prev.badge.dataset && prev.badge.dataset.rpPingAnim) {
    delete prev.badge.dataset.rpPingAnim;
  }
  pingAnims.delete(profileId);
}

function startPingAnim(profileId, explicitEl) {
  stopPingAnim(profileId);
  delays.set(profileId, "…");

  if (prefersReducedMotion()) {
    const badge = (explicitEl && explicitEl.isConnected && explicitEl.classList.contains("server-ping"))
      ? explicitEl
      : findPingBadge(profileId);
    if (badge) {
      badge.dataset.rpPingAnim = "1";
      badge.classList.remove("ping-good", "ping-warn", "ping-bad", "err");
      badge.classList.add("pinging");
      badge.textContent = "…";
    }
    if (explicitEl && explicitEl.isConnected && explicitEl !== badge) {
      explicitEl.textContent = "…";
    }
    pingAnims.set(profileId, { timer: 0, raf: 0, badge: badge || null });
    return;
  }

  let tick = 0;
  let trackedBadge = null;

  const renderFrame = () => {
    const badge = (explicitEl && explicitEl.isConnected && explicitEl.classList.contains("server-ping"))
      ? explicitEl
      : findPingBadge(profileId);
    const spin = PING_SPINNER_FRAMES[tick % PING_SPINNER_FRAMES.length];
    const num = String(10 + ((tick * 17 + profileId.length * 13) % 89));
    if (badge) {
      trackedBadge = badge;
      const entry = pingAnims.get(profileId);
      if (entry) entry.badge = badge;
      badge.dataset.rpPingAnim = "1";
      badge.classList.remove("ping-good", "ping-warn", "ping-bad", "err");
      badge.classList.add("pinging");
      badge.textContent = `${spin} ${num}`;
    }
    if (explicitEl && explicitEl.isConnected && explicitEl !== badge) {
      explicitEl.textContent = `${spin} ···`;
    }
    tick++;
  };

  renderFrame();
  const timer = setInterval(renderFrame, 60);
  pingAnims.set(profileId, { timer, raf: 0, badge: trackedBadge });
}

function finishPingAnim(profileId, finalLabel, explicitEl) {
  stopPingAnim(profileId);
  const badge = (explicitEl && explicitEl.isConnected && explicitEl.classList.contains("server-ping"))
    ? explicitEl
    : findPingBadge(profileId);

  if (explicitEl && explicitEl.isConnected && explicitEl !== badge) {
    explicitEl.textContent = finalLabel === "ошибка" ? "Ошибка" : finalLabel;
  }
  if (!badge) return;

  badge.classList.remove("pinging");
  applyPingTone(badge, finalLabel);

  if (prefersReducedMotion()) {
    delete badge.dataset.rpPingAnim;
    badge.textContent = finalLabel;
    return;
  }

  badge.dataset.rpPingAnim = "1";

  const chars = Array.from(finalLabel);
  const duration = 140;
  const start = performance.now();
  let lastStep = -1;
  const state = { timer: 0, raf: 0, badge };
  pingAnims.set(profileId, state);

  const step = (now) => {
    if (!badge.isConnected) {
      stopPingAnim(profileId);
      return;
    }
    const elapsed = now - start;
    const progress = Math.min(1, elapsed / duration);
    if (progress >= 1) {
      badge.textContent = finalLabel;
      delete badge.dataset.rpPingAnim;
      pingAnims.delete(profileId);
      return;
    }
    const stepIdx = Math.floor(elapsed / 42);
    if (stepIdx !== lastStep) {
      lastStep = stepIdx;
      const revealCount = Math.floor(progress * chars.length);
      let out = "";
      for (let i = 0; i < chars.length; i++) {
        const ch = chars[i];
        if (ch === " " || i < revealCount) {
          out += ch;
        } else {
          out += PING_REVEAL_GLYPHS[Math.floor(Math.random() * PING_REVEAL_GLYPHS.length)];
        }
      }
      badge.textContent = out;
    }
    state.raf = requestAnimationFrame(step);
  };

  state.raf = requestAnimationFrame(step);
}

async function pingProfile(p, badgeEl) {
  startPingAnim(p.id, badgeEl);
  let result = "ошибка";
  try {
    const {delay} = await api("/api/action", {action: "delay", id: p.id}, 8000);
    result = delay + " мс";
  } catch {
    result = "ошибка";
  }
  delays.set(p.id, result);
  finishPingAnim(p.id, result, badgeEl);
  if (window.RouteGlobe) {
    window.RouteGlobe.update(buildGlobePayload(activeProfileObj(), Boolean(current.running)));
  }
}

async function pingServerList(items) {
  const queue = [...items];
  const activeId = model.settings?.activeProfile || "";
  const workers = Array.from({length: Math.min(4, queue.length)}, async () => {
    while (queue.length) {
      const p = queue.shift();
      await pingProfile(p, null);
      if (p.id === activeId) {
        syncShell();
      }
    }
  });
  await Promise.all(workers);
  if (window.RouteGlobe) {
    window.RouteGlobe.update(buildGlobePayload(activeProfileObj(), Boolean(current.running)));
  }
  if (page === "home") syncShell();
}

function parseSubUsage(raw) {
  if (!raw || typeof raw !== "string") return null;
  const map = {};
  for (const part of raw.split(/[;,\s]+/)) {
    const eq = part.indexOf("=");
    if (eq <= 0) continue;
    const k = part.slice(0, eq).trim().toLowerCase();
    const v = Number(part.slice(eq + 1).trim());
    if (Number.isFinite(v) && v >= 0) map[k] = v;
  }
  const upload = map.upload || 0;
  const download = map.download || 0;
  const total = map.total || 0;
  const expire = map.expire || 0;
  if (upload === 0 && download === 0 && total === 0 && expire === 0) return null;
  return {used: upload + download, total, expire};
}

function fmtSubTraffic(bytes) {
  if (bytes >= 1024 ** 4) return (bytes / (1024 ** 4)).toFixed(2).replace(".", ",") + " ТБ";
  if (bytes >= 1024 ** 3) return (bytes / (1024 ** 3)).toFixed(1).replace(".", ",") + " ГБ";
  if (bytes >= 1024 ** 2) return (bytes / (1024 ** 2)).toFixed(0) + " МБ";
  return Math.max(0, Math.round(bytes / 1024)) + " КБ";
}

function renderSubUsageBar(raw) {
  const u = parseSubUsage(raw);
  if (!u) return null;
  let trafficText = "";
  let pct = -1;
  let barClass = "";
  if (u.total > 0) {
    pct = Math.min(100, Math.max(0, Math.round((u.used / u.total) * 100)));
    trafficText = `${fmtSubTraffic(u.used)} / ${fmtSubTraffic(u.total)}`;
    if (pct >= 95) barClass = " danger";
    else if (pct >= 80) barClass = " warn";
  } else if (u.used > 0) {
    trafficText = `${fmtSubTraffic(u.used)} · безлимит`;
  }
  let expireText = "";
  let expireClass = "";
  if (u.expire > 0) {
    const expMs = u.expire * 1000;
    const d = new Date(expMs);
    const dd = String(d.getDate()).padStart(2, "0");
    const mm = String(d.getMonth() + 1).padStart(2, "0");
    const yyyy = d.getFullYear();
    const diffDays = Math.ceil((expMs - Date.now()) / 86400000);
    if (diffDays <= 0) {
      expireText = `Истекла ${dd}.${mm}.${yyyy}`;
      expireClass = " danger";
    } else if (diffDays <= 3) {
      expireText = `До ${dd}.${mm}.${yyyy} (${diffDays} дн.)`;
      expireClass = " warn";
    } else {
      expireText = `До ${dd}.${mm}.${yyyy}`;
    }
  }
  const metaRow = children(element("div", undefined, "sub-usage-meta"),
    element("span", trafficText, "sub-usage-traffic"),
    element("span", expireText, "sub-usage-expire" + expireClass)
  );
  const wrap = children(element("div", undefined, "sub-usage"), metaRow);
  if (pct >= 0) {
    const fill = element("div", undefined, "sub-usage-fill" + barClass);
    fill.style.width = `${pct}%`;
    wrap.append(children(element("div", undefined, "sub-usage-track"), fill));
  }
  return wrap;
}

function srvLineIcon(kind) {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("width", "15");
  svg.setAttribute("height", "15");
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", "1.5");
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  svg.setAttribute("aria-hidden", "true");
  const shapes = {
    edit: [["path", {d: "M12 20h9"}], ["path", {d: "M16.5 3.5a2.12 2.12 0 1 1 3 3L7 19l-4 1 1-4Z"}]],
    close: [["path", {d: "M18 6 6 18"}], ["path", {d: "m6 6 12 12"}]],
    refresh: [["path", {d: "M21 12a9 9 0 1 1-2.64-6.36"}], ["path", {d: "M21 3v6h-6"}]]
  }[kind] || [];
  for (const [tag, attrs] of shapes) {
    const el = document.createElementNS(ns, tag);
    for (const [k, v] of Object.entries(attrs)) el.setAttribute(k, v);
    svg.appendChild(el);
  }
  return svg;
}

function renderRightSidebar(targetEl) {
  const listEl = targetEl || $("server-list");
  if (!listEl) return;
  const profiles = model.settings?.profiles || [];
  const subs = model.settings?.subscriptions || [];
  const q = rightSearch.trim().toLowerCase();
  const filtered = profiles.filter(p => {
    const t = (p.outbound?.type || "").toLowerCase();
    const geo = geoForProfile(p);
    const matchFilter =
      rightFilter === "all" ||
      (rightFilter === "socks" && t === "socks") ||
      (rightFilter === "http" && t === "http") ||
      (rightFilter === "vless" && t === "vless") ||
      (rightFilter === "other" && !["socks", "http", "vless"].includes(t));
    const hay = [p.name, p.outbound?.server, t, geo?.country, geo?.city].filter(Boolean).join(" ").toLowerCase();
    return matchFilter && (!q || hay.includes(q));
  });

  const activeNodeTag = "node-" + (model.settings?.activeProfile || "");
  const targetGroup = null;

  const controlsBar = document.querySelector(".servers-page-controls");
  if (controlsBar) controlsBar.hidden = profiles.length === 0;

  if (!filtered.length && !(subs.length && !q && rightFilter === "all")) {
    if (profiles.length) {
      listEl.replaceChildren(element("p", "Ничего не найдено", "muted"));
    } else {
      const emptyBox = children(element("div", undefined, "panel"),
        element("p", "Серверов пока нет. Нажмите «+» выше или добавьте сервер прямо сейчас.", "muted"),
        button("Добавить сервер", () => addProfile(), "primary"));
      listEl.replaceChildren(emptyBox);
    }
    return;
  }

  const renderServerItem = (p, fromSub = false) => {
    const nodeTag = "node-" + p.id;
    const isSel = activeNodeTag === nodeTag;
    const rawType = (p.outbound?.type || "").toLowerCase();
    const type = rawType === "socks" ? "SOCKS5" : rawType === "hysteria2" ? "HY2" : rawType === "wireguard" ? "WG" : rawType === "shadowsocks" ? "SS" : rawType.toUpperCase();
    const geo = geoForProfile(p);
    const code = (geo?.countryCode || (window.RouteGlobe ? window.RouteGlobe.coordsForName(p.name)?.code : "") || "").toUpperCase();
    const locText = geo
      ? [geo.country, geo.city].filter(Boolean).join(", ")
      : `${p.outbound?.server || ""}:${p.outbound?.server_port || ""}`;
    const delayLabel = delays.get(p.id) || "пинг";
    const isPinging = pingAnims.has(p.id) && pingAnims.get(p.id).timer;
    const pingBadge = element("button", isPinging ? "…" : delayLabel, "server-ping" + (isPinging ? " pinging" : ""));
    pingBadge.type = "button";
    pingBadge.dataset.pingId = p.id;
    if (!isPinging) applyPingTone(pingBadge, delayLabel);
    pingBadge.title = "Проверить задержку через сервер";
    pingBadge.addEventListener("click", async e => {
      e.stopPropagation();
      await pingProfile(p, pingBadge);
      if (p.id === model.settings?.activeProfile) syncShell();
    });
    const editBtn = children(element("button", undefined, "server-mini-btn"), srvLineIcon("edit"));
    editBtn.type = "button";
    editBtn.setAttribute("aria-label", p.source ? "Переименовать сервер" : "Редактировать сервер");
    editBtn.title = p.source ? "Переименовать сервер" : "Редактировать сервер";
    editBtn.addEventListener("click", e => {
      e.stopPropagation();
      if (p.source) renameServerDialog(p);
      else openServerEditor(p.id, false);
    });
    const delBtn = children(element("button", undefined, "server-mini-btn del"), srvLineIcon("close"));
    delBtn.type = "button";
    delBtn.setAttribute("aria-label", "Удалить сервер");
    delBtn.title = "Удалить сервер";
    delBtn.addEventListener("click", e => {
      e.stopPropagation();
      confirmAction("Удалить сервер?", p.name, {action: "remove-profile", id: p.id});
    });
    const metaChildren = [
      element("span", type, "sub-proto-badge"),
      element("span", locText, "sub-loc-text")
    ];
    if (p.outbound?.insecure) {
      const warnTag = element("span", "TLS off", "server-warn-tag");
      warnTag.title = "Отключена проверка TLS-сертификата (insecure: true)";
      metaChildren.push(warnTag);
    }
    const metaNode = children(element("span", undefined, "server-type sub-meta"), ...metaChildren);
    const flagEl = element("span", code || "—", "server-flag");
    const item = children(
      element("div", undefined, "server-item" + (isSel ? " selected" : "") + (fromSub ? " from-sub" : "")),
      flagEl,
      children(element("span", undefined, "server-info"),
        element("span", p.name, "server-city"),
        metaNode),
      children(element("span", undefined, "server-acts"), pingBadge, editBtn, delBtn)
    );
    item.tabIndex = 0;
    item.setAttribute("role", "option");
    item.setAttribute("aria-selected", String(isSel));
    const selectServer = () => {
      if (targetGroup) {
        if (!current.running) {
          notify("Подключите Rift, чтобы переключить сервер в группе", true);
          return;
        }
        run({action: "select-group-member", id: targetGroup.tag, value: nodeTag}, `Группа «${targetGroup.name}» → ${p.name}`);
      } else {
        run({action: "profile", id: p.id}, `Активный сервер: ${p.name}`);
      }
    };
    item.addEventListener("click", selectServer);
    item.addEventListener("keydown", e => {
      if (e.target === item && (e.key === "Enter" || e.key === " ")) {
        e.preventDefault();
        selectServer();
      }
    });
    return item;
  };

  // Group into Local Servers + collapsible Subscription sections with responsive 2-column grids
  const nodes = [];
  const locals = filtered.filter(p => !p.source);
  if (locals.length) {
    nodes.push(children(
      element("section", undefined, "server-section"),
      children(element("div", undefined, "server-sec-head"),
        element("span", `Локальные (${locals.length})`)),
      children(element("div", undefined, "server-grid"),
        ...locals.map(p => renderServerItem(p, false)))
    ));
  }
  const reduced = prefersReducedMotion();
  pruneStaleSubRefs(subs);
  for (const sub of subs) {
    const subItems = filtered.filter(p => p.source === sub.id);
    if (!subItems.length && q) continue;
    const isCollapsed = !q && collapsedSubs.has(sub.id);
    const fxRaw = pendingSubFx.get(sub.id);
    const fx = fxRaw && fxRaw.refreshId === subRefreshIds.get(sub.id) ? fxRaw : null;
    if (fxRaw) pendingSubFx.delete(sub.id);
    const wasExpanding = expandingSubs.has(sub.id);
    if (wasExpanding) expandingSubs.delete(sub.id);
    const isRefreshing = refreshingSubs.has(sub.id);

    // If refresh returned identical servers (same IDs + sigs), reuse existing DOM nodes with a soft card-only signal pulse
    const existingSec = subSectionEls.get(sub.id);
    const existingGrid = existingSec && existingSec.querySelector(".server-grid-sub");
    if (fx && !reduced && !isCollapsed && existingSec && existingGrid && existingSec.parentElement === listEl) {
      const existingItems = Array.from(existingGrid.querySelectorAll(".server-item.from-sub"));
      const sameShape = existingItems.length === subItems.length && subItems.length === fx.prevMap.size &&
        subItems.every(p => fx.prevMap.get(p.id) === subProfileSig(p));
      if (sameShape) {
        clearSubFxClasses(existingSec);
        const btn = subRefreshBtns.get(sub.id);
        if (btn) btn.classList.remove("is-refreshing");
        window.RouteEffects?.markSubSectionManaged?.(existingSec);
        // Restart ~140ms settle + soft signal capture strictly on visible cards (capped at SUB_STAGGER_CAP)
        void existingGrid.offsetWidth;
        const targets = pickVisibleSubCards(existingItems, listEl);
        for (let i = 0; i < targets.length; i++) {
          const el = targets[i];
          el.style.setProperty("--rift-delay", `${i * SUB_SOFT_STEP_MS}ms`);
          el.classList.add("rift-settle", "rift-soft");
        }
        scheduleSubFxCleanup(sub.id, existingSec, targets.length * SUB_SOFT_STEP_MS + SUB_SETTLE_MS + 40);
        queueMicrotask(() => {
          window.RouteEffects?.refreshSubRows?.(existingSec, { cap: SUB_STAGGER_CAP, stepMs: SUB_SOFT_STEP_MS });
        });
        nodes.push(existingSec);
        continue;
      }
    }

    const toggleSubBtn = element("button", `${isCollapsed ? "▸" : "▾"} ${sub.name} (${subItems.length})`, "sub-collapse-btn");
    toggleSubBtn.type = "button";
    toggleSubBtn.title = isCollapsed ? "Показать серверы подписки" : "Скрыть серверы подписки";
    toggleSubBtn.addEventListener("click", () => {
      if (collapsedSubs.has(sub.id)) {
        collapsedSubs.delete(sub.id);
        if (!prefersReducedMotion()) expandingSubs.add(sub.id);
      } else {
        collapsedSubs.add(sub.id);
      }
      saveCollapsedSubs();
      renderRightSidebar();
    });
    const pingSubBtn = children(element("button", undefined, "server-mini-btn"), boltSvgIcon());
    pingSubBtn.type = "button";
    pingSubBtn.title = "Пинговать все серверы подписки";
    pingSubBtn.addEventListener("click", () => {
      if (collapsedSubs.has(sub.id)) {
        collapsedSubs.delete(sub.id);
        saveCollapsedSubs();
        renderRightSidebar();
      }
      pingServerList(subItems);
    });
    const renameSubBtn = children(element("button", undefined, "server-mini-btn"), srvLineIcon("edit"));
    renameSubBtn.type = "button";
    renameSubBtn.title = "Переименовать подписку";
    renameSubBtn.addEventListener("click", () => renameSubscriptionDialog(sub));
    const refreshBtn = children(element("button", undefined, "server-mini-btn" + (isRefreshing ? " is-refreshing" : "")), srvLineIcon("refresh"));
    refreshBtn.type = "button";
    refreshBtn.title = "Обновить подписку";
    refreshBtn.addEventListener("click", () => refreshSubscription(sub));
    subRefreshBtns.set(sub.id, refreshBtn);
    const rmSubBtn = children(element("button", undefined, "server-mini-btn del"), srvLineIcon("close"));
    rmSubBtn.type = "button";
    rmSubBtn.title = "Удалить подписку и все её серверы";
    rmSubBtn.addEventListener("click", () => confirmAction("Удалить подписку?", sub.name, {action: "remove-subscription", id: sub.id}));
    const secHead = children(element("div", undefined, "server-sec-head sub-head"),
      toggleSubBtn,
      children(element("div", undefined, "server-sec-actions"), pingSubBtn, renameSubBtn, refreshBtn, rmSubBtn));
    const sec = element("section", undefined, "server-section");
    sec.append(secHead);
    const usageBar = renderSubUsageBar(sub.usage);
    if (usageBar) sec.append(usageBar);
    subSectionEls.set(sub.id, sec);
    let animateCleanup = false;
    let triggerScramble = false;
    let scrambleStep = SUB_STAGGER_STEP_MS;
    if (!isCollapsed) {
      const renderedCards = subItems.map((p, idx) => {
        const card = renderServerItem(p, true);
        if (!reduced && isRefreshing) {
          if (idx < SUB_STAGGER_CAP) {
            card.setAttribute("data-sub-refreshing", "true");
            card.classList.add("is-glitching", "is-sub-refreshing");
            card.style.setProperty("--rift-delay", `${(idx % 4) * 55}ms`);
          } else if (idx < 24) {
            card.setAttribute("data-sub-refreshing", "true");
          }
        }
        if (!reduced && idx < SUB_STAGGER_CAP) {
          if (fx) {
            const prevSig = fx.prevMap.get(p.id);
            if (prevSig === undefined) {
              card.style.setProperty("--rift-delay", `${idx * SUB_STAGGER_STEP_MS}ms`);
              card.classList.add("rift-settle", "rift-new");
              animateCleanup = true;
              triggerScramble = true;
            } else if (prevSig !== subProfileSig(p)) {
              card.style.setProperty("--rift-delay", `${idx * SUB_STAGGER_STEP_MS}ms`);
              card.classList.add("rift-settle", "rift-updated");
              animateCleanup = true;
              triggerScramble = true;
            } else {
              card.style.setProperty("--rift-delay", `${idx * SUB_SOFT_STEP_MS}ms`);
              card.classList.add("rift-settle", "rift-soft");
              animateCleanup = true;
              triggerScramble = true;
              if (scrambleStep > SUB_SOFT_STEP_MS) scrambleStep = SUB_SOFT_STEP_MS;
            }
          } else if (wasExpanding) {
            card.style.setProperty("--rift-delay", `${idx * SUB_STAGGER_STEP_MS}ms`);
            card.classList.add("rift-expand");
            animateCleanup = true;
          }
        }
        return card;
      });
      if (!reduced && isRefreshing) {
        subActiveCardEls.set(sub.id, renderedCards.slice(0, 24));
      }
      sec.append(children(element("div", undefined, "server-grid server-grid-sub"), ...renderedCards));
      if (fx || isRefreshing || wasExpanding) {
        window.RouteEffects?.markSubSectionManaged?.(sec);
      }
      if (animateCleanup) {
        scheduleSubFxCleanup(sub.id, sec, SUB_FX_CLEANUP_MS);
      }
      if (triggerScramble) {
        const capturedSec = sec;
        const capturedStep = scrambleStep;
        queueMicrotask(() => {
          window.RouteEffects?.refreshSubRows?.(capturedSec, { cap: SUB_STAGGER_CAP, stepMs: capturedStep });
        });
      }
    }
    nodes.push(sec);
  }
  listEl.replaceChildren(...nodes);
}

function servers() {
  const searchInput = document.createElement("input");
  searchInput.type = "text";
  searchInput.className = "search-input";
  searchInput.id = "server-search";
  searchInput.placeholder = "Поиск";
  searchInput.setAttribute("aria-label", "Поиск сервера");
  searchInput.autocomplete = "off";
  searchInput.spellcheck = false;
  searchInput.value = rightSearch;
  searchInput.addEventListener("input", e => {
    rightSearch = e.target.value;
    renderRightSidebar();
  });
  const searchBox = children(element("div", undefined, "search-box"), searchSvgIcon(), searchInput);

  rightFilter = "all";
  const controlsBar = children(element("div", undefined, "servers-page-controls"), searchBox);
  controlsBar.hidden = (model.settings?.profiles || []).length === 0;

  const listEl = element("div", undefined, "server-list");
  listEl.id = "server-list";
  listEl.setAttribute("role", "listbox");
  listEl.setAttribute("aria-label", "Список серверов");
  renderRightSidebar(listEl);

  return [controlsBar, listEl];
}
