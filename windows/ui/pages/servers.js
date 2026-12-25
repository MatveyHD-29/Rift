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

function addProfile() {
  const kind = select({links:"Ссылки или JSON конфиг", subscription:"Подписка", manual:"Вручную"}, "links");
  const content = element("div");
  let submit;
  const pasteBtn = button("Вставить из буфера обмена", async () => {
    try {
      const clip = (await navigator.clipboard.readText()).trim();
      if (!clip) {
        notify("Буфер обмена пуст", true, true);
        return;
      }
      const looksLikeSub = /^https?:\/\//i.test(clip) && !clip.includes("@") && !clip.includes("\n");
      if (looksLikeSub) {
        kind.value = "subscription";
        fields();
        const urlInput = content.querySelector("input[type='password'], input[type='text']:last-of-type");
        if (urlInput) urlInput.value = clip;
        notify("URL подписки вставлен из буфера", false, true);
      } else {
        kind.value = "links";
        fields();
        const ta = content.querySelector("textarea");
        if (ta) ta.value = clip;
        notify(clip.startsWith("{") || clip.startsWith("[") ? "JSON конфиг вставлен из буфера" : "Ссылка вставлена из буфера", false, true);
      }
    } catch {
      notify("Нет доступа к буферу обмена — вставьте вручную (Ctrl+V)", true, true);
    }
  });
  pasteBtn.style.width = "100%";

  function fields() {
    const name = input("text", "Необязательно");
    const address = input("password", "https://…");
    const links = element("textarea");
    links.placeholder = "vless://, anytls://, hy2://, socks5:// или sing-box JSON…";
    const field = (label, node) => children(element("label", undefined, "dialog-field"), element("span", label), node);
    if (kind.value === "links") {
      content.replaceChildren(field("Ссылки (по одной на строку) или JSON конфиг", links));
      submit = () => act({action:"profiles",text:links.value}, result =>
        `Добавлено: ${result.imported}. Пропущено: ${result.rejected}.`);
    } else if (kind.value === "manual") {
      submit = serverForm(content);
    } else {
      content.replaceChildren(field("Название",name),field("Ссылка подписки",address));
      submit = () => act({action:"subscription",name:name.value,value:address.value},"Подписка добавлена");
    }
  }
  kind.onchange = fields;
  fields();
  dialog("Добавить серверы", [["Источник", kind]], () => submit(), "Добавить");
  $("modal-fields").prepend(pasteBtn);
  $("modal-fields").append(content);
}

function serverForm(container, profile = {}, copy = false) {
  const protocols = {
    socks:"SOCKS5", http:"HTTP / HTTPS", vless:"VLESS", vmess:"VMess", shadowsocks:"Shadowsocks",
    trojan:"Trojan", hysteria2:"Hysteria 2", tuic:"TUIC", anytls:"AnyTLS", wireguard:"WireGuard"
  };
  const original = profile.outbound || {};
  const name = input("text","Название",copy ? profile.name+" — копия" : profile.name);
  const address = input("text","server.example",original.server);
  const port = input("number","443",original.server_port);
  port.min = 1;
  port.max = 65535;
  const details = element("div");
  const type = select(protocols,original.type || "vless",renderFields);
  type.disabled = Boolean(profile.id);
  const field = (label, node) => children(element("label",undefined,"dialog-field"),element("span",label),node);
  let parameters = {};

  function renderFields() {
    const protocol = type.value;
    const previous = original.type === protocol ? original : {};
    parameters = {server:address,server_port:port};
    details.replaceChildren();

    function control(parent, key, label, node) {
      parameters[key] = node;
      parent.append(field(label,node));
      return node;
    }

    function textField(parent, key, label, value, fieldType = "text") {
      const field = input(fieldType,"",value);
      return control(parent,key,label,field);
    }

    function choices(key, label, values, value, parent = details) {
      const options = {...values};
      if (value && !Object.hasOwn(options,value)) options[value] = value;
      return control(parent,key,label,select(options,value ?? ""));
    }

    const passwordProtocols = ["socks","http","shadowsocks","trojan","hysteria2","tuic","anytls"];
    if (["socks","http"].includes(protocol)) textField(details,"username","Имя пользователя",previous.username);
    if (["vless","vmess","tuic"].includes(protocol)) textField(details,"uuid","UUID",previous.uuid,"password");
    if (passwordProtocols.includes(protocol)) textField(details,"password","Пароль",previous.password,"password");
    if (protocol === "shadowsocks") textField(details,"method","Метод шифрования",previous.method);
    if (protocol === "vless") choices("flow","Поток",{"":"По умолчанию","xtls-rprx-vision":"XTLS Vision"},previous.flow);
    if (protocol === "vmess") {
      choices("security","Шифрование",{"":"По умолчанию",auto:"Auto","aes-128-gcm":"AES-128-GCM","chacha20-poly1305":"ChaCha20-Poly1305",none:"None",zero:"Zero"},previous.security);
      textField(details,"alter_id","Alter ID",previous.alter_id,"number");
    }

    if (protocol === "wireguard") {
      const addrVal = Array.isArray(previous.address) ? previous.address.join(", ") : (previous.address || "10.0.0.2/32");
      textField(details,"private_key","Приватный ключ клиента",previous.private_key,"password");
      textField(details,"peer_public_key","Публичный ключ сервера",previous.peer_public_key);
      textField(details,"pre_shared_key","Pre-shared ключ (необязательно)",previous.pre_shared_key,"password");
      textField(details,"address","Локальные IP (через запятую)",addrVal);
      textField(details,"mtu","MTU (1280–1500)",previous.mtu || 1280,"number");
    }
    if (!["socks","shadowsocks","wireguard"].includes(protocol)) {
      const required = ["trojan","hysteria2","tuic","anytls"].includes(protocol);
      const security = previous.tls || {};
      const tlsMode = security.reality?.enabled ? "reality" : security.enabled || required ? "tls" : "";
      const mode = choices("tls","TLS",{
        ...(!required ? {"":"Выключено"} : {}), tls:"TLS",
        ...(["vless","vmess","trojan"].includes(protocol) ? {reality:"Reality"} : {})
      },tlsMode);
      const tlsFields = element("div",undefined,"subfields");
      textField(tlsFields,"server_name","SNI",security.server_name);
      textField(tlsFields,"alpn","ALPN через запятую",security.alpn?.join(", "));
      textField(tlsFields,"fingerprint","Отпечаток uTLS",security.utls?.fingerprint);
      const reality = element("div");
      textField(reality,"public_key","Публичный ключ Reality",security.reality?.public_key);
      textField(reality,"short_id","Short ID",security.reality?.short_id);
      details.append(children(tlsFields,reality));
      mode.onchange = () => {
        tlsFields.hidden = mode.value === "";
        reality.hidden = mode.value !== "reality";
      };
      mode.onchange();
    }

    if (["vless","vmess","trojan"].includes(protocol)) {
      const transport = previous.transport || {};
      const mode = choices("transport","Транспорт",{"":"TCP",ws:"WebSocket",grpc:"gRPC",http:"HTTP",httpupgrade:"HTTP Upgrade",quic:"QUIC"},transport.type);
      const transportFields = element("div",undefined,"subfields");
      const host = Array.isArray(transport.host) ? transport.host.join(", ") : transport.host;
      const header = transport.headers?.Host;
      const hostField = textField(transportFields,"transport_host","Host",host ?? (Array.isArray(header) ? header.join(", ") : header));
      const pathField = textField(transportFields,"path","Путь",transport.path);
      const service = textField(transportFields,"service_name","Сервис gRPC",transport.service_name);
      const early = textField(transportFields,"max_early_data","Ранние данные WebSocket, байт",transport.max_early_data,"number");
      const earlyHeader = textField(transportFields,"early_data_header_name","Заголовок ранних данных",transport.early_data_header_name);
      details.append(transportFields);
      mode.onchange = () => {
        const pathBased = ["ws","http","httpupgrade"].includes(mode.value);
        for (const field of [hostField,pathField]) field.parentElement.hidden = !pathBased;
        service.parentElement.hidden = mode.value !== "grpc";
        for (const field of [early,earlyHeader]) field.parentElement.hidden = mode.value !== "ws";
        transportFields.hidden = !pathBased && mode.value !== "grpc";
      };
      mode.onchange();
    }

    const advanced = element("details",undefined,"profile-advanced");
    advanced.append(element("summary","Дополнительно"));
    if (["socks","vless","vmess","shadowsocks","trojan","hysteria2","tuic"].includes(protocol)) {
      choices("network","Разрешённый трафик",{"":"TCP и UDP",tcp:"Только TCP",udp:"Только UDP"},previous.network,advanced);
    }
    if (["vless","vmess"].includes(protocol)) {
      choices("packet_encoding","Кодирование UDP",{"":"По умолчанию",xudp:"XUDP",packetaddr:"PacketAddr"},previous.packet_encoding,advanced);
    }
    choices("tcp_fast_open","TCP Fast Open",{false:"Выключено",true:"Включено"},String(Boolean(previous.tcp_fast_open)),advanced);
    if (["socks","shadowsocks"].includes(protocol)) {
      choices("udp_over_tcp","UDP поверх TCP",{false:"Выключено",true:"Включено"},String(Boolean(previous.udp_over_tcp)),advanced);
    }
    if (["vless","vmess","shadowsocks","trojan"].includes(protocol)) {
      choices("multiplex","Мультиплексирование",{false:"Выключено",true:"Включено"},String(Boolean(previous.multiplex?.enabled)),advanced);
    }
    if (protocol === "tuic") {
      choices("congestion_control","Контроль перегрузки",{"":"По умолчанию",cubic:"CUBIC",bbr:"BBR",new_reno:"New Reno"},previous.congestion_control,advanced);
      choices("udp_relay_mode","Режим UDP",{"":"По умолчанию",native:"Native",quic:"QUIC"},previous.udp_relay_mode,advanced);
    }
    const upstreams = Object.fromEntries((model.settings.profiles || []).filter(item =>
      item.id !== profile.id || copy).map(item => [item.id,item.name]));
    const upstream = previous.detour?.startsWith("node-") ? previous.detour.slice(5) : "";
    if (!previous.detour || upstream) {
      choices("upstream","Подключаться к серверу через",{"":"Напрямую",...upstreams},upstream,advanced);
    }
    details.append(advanced);
  }

  container.replaceChildren(field("Протокол",type),field("Название",name),
    children(element("div",undefined,"address-fields"),field("Адрес",address),field("Порт",port)),details);
  renderFields();
  return () => act({
    action:copy ? "copy-profile" : "save-profile", id:profile.id, name:name.value,
    profile:{type:type.value,fields:Object.fromEntries(Object.entries(parameters).map(([key,node]) => [key,node.value]))}
  },current.running ? "Сервер сохранён. Переподключитесь для применения" : "Сервер сохранён");
}

async function openServerEditor(id, copy) {
  try {
    const {profile} = await api("/api/action",{action:"profile-details",id});
    const content = element("div");
    const save = serverForm(content, profile, copy);
    dialog(copy ? "Копия сервера" : "Редактировать сервер",[],save);
    $("modal-fields").append(content);
  } catch (error) {
    notify(error.message,true);
  }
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

  if (!filtered.length && !(subs.length && !q && rightFilter === "all")) {
    listEl.replaceChildren(element("p", profiles.length ? "Ничего не найдено" : "Нажмите «+ Сервер» выше", "muted"));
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
    const pingBadge = element("span", isPinging ? "…" : delayLabel, "server-ping" + (isPinging ? " pinging" : ""));
    pingBadge.dataset.pingId = p.id;
    if (!isPinging) applyPingTone(pingBadge, delayLabel);
    pingBadge.title = "Проверить задержку через сервер";
    pingBadge.addEventListener("click", async e => {
      e.stopPropagation();
      await pingProfile(p, pingBadge);
      if (p.id === model.settings?.activeProfile) syncShell();
    });
    const editBtn = children(element("span", undefined, "server-mini-btn"), srvLineIcon("edit"));
    editBtn.title = p.source ? "Переименовать сервер" : "Редактировать сервер";
    editBtn.addEventListener("click", e => {
      e.stopPropagation();
      if (p.source) renameServerDialog(p);
      else openServerEditor(p.id, false);
    });
    const delBtn = children(element("span", undefined, "server-mini-btn del"), srvLineIcon("close"));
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
      element("button", undefined, "server-item" + (isSel ? " selected" : "") + (fromSub ? " from-sub" : "")),
      flagEl,
      children(element("span", undefined, "server-info"),
        element("span", p.name, "server-city"),
        metaNode),
      children(element("span", undefined, "server-acts"), pingBadge, editBtn, delBtn)
    );
    item.type = "button";
    item.setAttribute("role", "option");
    item.setAttribute("aria-selected", String(isSel));
    item.addEventListener("click", () => {
      if (targetGroup) {
        if (!current.running) {
          notify("Подключите Rift, чтобы переключить сервер в группе", true);
          return;
        }
        run({action: "select-group-member", id: targetGroup.tag, value: nodeTag}, `Группа «${targetGroup.name}» → ${p.name}`);
      } else {
        run({action: "profile", id: p.id}, `Активный сервер: ${p.name}`);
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

  const listEl = element("div", undefined, "server-list");
  listEl.id = "server-list";
  listEl.setAttribute("role", "listbox");
  listEl.setAttribute("aria-label", "Список серверов");
  renderRightSidebar(listEl);

  return [controlsBar, listEl];
}
