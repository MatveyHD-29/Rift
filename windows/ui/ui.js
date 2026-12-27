"use strict";

const $ = id => document.getElementById(id);

function pluralRu(n, one, few, many) {
  const abs = Math.abs(n) % 100;
  const mod = abs % 10;
  if (abs > 10 && abs < 20) return `${n} ${many}`;
  if (mod === 1) return `${n} ${one}`;
  if (mod >= 2 && mod <= 4) return `${n} ${few}`;
  return `${n} ${many}`;
}

function element(tag, text, className) {
  const node = document.createElement(tag);
  if (text !== undefined) node.textContent = text;
  if (className) node.className = className;
  return node;
}

function button(text, click, className) {
  const node = element("button", text, className);
  node.type = "button";
  node.addEventListener("click", click);
  return node;
}

function children(node, ...items) {
  node.append(...items);
  return node;
}

function panel(title, ...items) {
  const section = element("section", undefined, "panel");
  if (title) section.append(children(element("div", undefined, "section-head"), element("h2", title)));
  return children(section, ...items);
}

let openSelectMenu = null;
function closeSelectMenu(restoreFocus = false) {
  if (!openSelectMenu) return;
  const {btn, menu} = openSelectMenu;
  btn.setAttribute("aria-expanded", "false");
  menu.remove();
  openSelectMenu = null;
  if (restoreFocus) btn.focus();
}
document.addEventListener("pointerdown", e => {
  if (openSelectMenu && !openSelectMenu.menu.contains(e.target) && !openSelectMenu.btn.contains(e.target)) {
    closeSelectMenu(false);
  }
});
document.addEventListener("keydown", e => {
  if (e.key === "Escape" && openSelectMenu) closeSelectMenu(true);
});
window.addEventListener("resize", () => closeSelectMenu(false));

function select(options, selected, change) {
  const entries = Object.entries(options || {});
  const wrap = element("div", undefined, "rp-select");
  const btn = element("button", undefined, "rp-select-btn");
  btn.type = "button";
  btn.setAttribute("aria-haspopup", "listbox");
  btn.setAttribute("aria-expanded", "false");
  const label = element("span", "", "rp-select-label");
  const chev = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  chev.setAttribute("class", "rp-select-chev");
  chev.setAttribute("viewBox", "0 0 24 24");
  chev.setAttribute("fill", "none");
  chev.setAttribute("stroke", "currentColor");
  chev.setAttribute("stroke-width", "2");
  const poly = document.createElementNS("http://www.w3.org/2000/svg", "polyline");
  poly.setAttribute("points", "6 9 12 15 18 9");
  chev.append(poly);
  btn.append(label, chev);
  wrap.append(btn);

  let currentVal = selected !== undefined && Object.prototype.hasOwnProperty.call(options, selected)
    ? String(selected)
    : (entries[0]?.[0] ?? "");
  let isDisabled = false;
  const syncLabel = () => {
    label.textContent = options[currentVal] ?? (entries[0]?.[1] ?? "—");
  };
  syncLabel();

  Object.defineProperty(wrap, "value", {
    get: () => currentVal,
    set: v => {
      currentVal = String(v ?? "");
      syncLabel();
    }
  });
  Object.defineProperty(wrap, "disabled", {
    get: () => isDisabled,
    set: v => {
      isDisabled = Boolean(v);
      btn.disabled = isDisabled;
    }
  });
  Object.defineProperty(wrap, "options", {
    get: () => entries
  });

  btn.addEventListener("click", e => {
    e.stopPropagation();
    if (isDisabled || !entries.length) return;
    if (openSelectMenu && openSelectMenu.btn === btn) {
      closeSelectMenu();
      return;
    }
    closeSelectMenu();
    const menu = element("div", undefined, "rp-select-menu");
    menu.setAttribute("role", "listbox");
    const optButtons = [];
    for (const [val, text] of entries) {
      const opt = element("button", undefined, "rp-select-opt" + (val === currentVal ? " active" : ""));
      opt.type = "button";
      opt.setAttribute("role", "option");
      opt.setAttribute("aria-selected", String(val === currentVal));
      opt.append(element("span", text));
      if (val === currentVal) opt.append(element("span", "✓", "rp-select-check"));
      opt.addEventListener("click", () => {
        const changed = currentVal !== val;
        currentVal = val;
        syncLabel();
        closeSelectMenu(true);
        if (changed) {
          if (change) change(currentVal);
          if (typeof wrap.onchange === "function") wrap.onchange();
          wrap.dispatchEvent(new Event("change"));
        }
      });
      optButtons.push(opt);
      menu.append(opt);
    }
    menu.addEventListener("keydown", ev => {
      const idx = optButtons.indexOf(document.activeElement);
      if (ev.key === "ArrowDown") {
        ev.preventDefault();
        optButtons[(idx + 1 + optButtons.length) % optButtons.length]?.focus();
      } else if (ev.key === "ArrowUp") {
        ev.preventDefault();
        optButtons[(idx - 1 + optButtons.length) % optButtons.length]?.focus();
      } else if (ev.key === "Home") {
        ev.preventDefault();
        optButtons[0]?.focus();
      } else if (ev.key === "End") {
        ev.preventDefault();
        optButtons[optButtons.length - 1]?.focus();
      } else if (ev.key === "Escape") {
        ev.preventDefault();
        closeSelectMenu(true);
      }
    });
    const host = wrap.closest("dialog[open]") || document.body;
    host.append(menu);
    const rect = btn.getBoundingClientRect();
    const menuW = Math.max(rect.width, 190);
    const maxLeft = Math.max(8, window.innerWidth - menuW - 8);
    menu.style.left = Math.min(rect.left, maxLeft) + "px";
    menu.style.minWidth = menuW + "px";
    const spaceBelow = window.innerHeight - rect.bottom - 12;
    if (spaceBelow < 180 && rect.top > 200) {
      menu.style.bottom = (window.innerHeight - rect.top + 4) + "px";
    } else {
      menu.style.top = (rect.bottom + 4) + "px";
    }
    btn.setAttribute("aria-expanded", "true");
    openSelectMenu = {btn, menu};
    const activeOpt = optButtons.find(o => o.classList.contains("active")) || optButtons[0];
    activeOpt?.focus();
  });
  btn.addEventListener("keydown", e => {
    if ((e.key === "ArrowDown" || e.key === "ArrowUp") && !isDisabled && entries.length) {
      e.preventDefault();
      btn.click();
    }
  });

  return wrap;
}

function input(type, placeholder, initial = "") {
  const field = element("input");
  if (type === "password") {
    field.type = "text";
    field.className = "masked-input";
  } else {
    field.type = type;
  }
  field.placeholder = placeholder;
  field.value = initial;
  field.autocomplete = "off";
  field.spellcheck = false;
  field.setAttribute("autocapitalize", "off");
  field.setAttribute("autocorrect", "off");
  field.setAttribute("data-lpignore", "true");
  field.setAttribute("data-form-type", "other");
  return field;
}

function setting(title, control) {
  control.setAttribute("aria-label", title);
  return children(element("div", undefined, "setting"), element("span", title), control);
}

let lastNotified;
let noticeTimer = null;
function notify(text, error = false) {
  const notice = $("notice");
  clearTimeout(noticeTimer);
  if (!text) {
    notice.hidden = true;
    return;
  }
  notice.textContent = text;
  notice.className = error ? "error" : "";
  notice.hidden = false;
  noticeTimer = setTimeout(() => { notice.hidden = true; }, error ? 5500 : 4000);
}

let modalSubmit;
function dialog(title, fields, onSubmit, submitText = "Сохранить", hideCancel = false) {
  $("modal-title").textContent = title;
  $("modal-submit").textContent = submitText;
  $("cancel-modal").hidden = Boolean(hideCancel);
  $("modal-error").textContent = "";
  $("modal-fields").replaceChildren(...fields.map(([name, control]) => {
    const tag = control?.classList?.contains("icon-dropdown") ? "div" : "label";
    return children(element(tag, undefined, "dialog-field"), element("span", name), control);
  }));
  modalSubmit = onSubmit;
  $("modal").showModal();
}

$("modal-form").addEventListener("submit", async event => {
  event.preventDefault();
  $("modal-submit").disabled = true;
  try {
    if (await modalSubmit() !== false) $("modal").close();
  } catch (error) {
    $("modal-error").textContent = error.message;
  } finally {
    $("modal-submit").disabled = false;
  }
});
$("cancel-modal").onclick = $("close-modal").onclick = () => $("modal").close();
$("modal")?.addEventListener("close", closeSelectMenu);

function confirmAction(title,text,payload) {
  dialog(title,[],() => act(payload),"Удалить");
  $("modal-fields").append(element("p",text,"muted"));
}

function goTo(section) {
  page = section;
  notify("");
  window.scrollTo(0,0);
  render();
}

function activeProfileObj() {
  const profiles = model.settings?.profiles || [];
  return profiles.find(p => p.id === model.settings?.activeProfile) || profiles[0] || null;
}

function formatDuration(startedAt) {
  if (!startedAt) return "00:00:00";
  const sec = Math.max(0, Math.floor((Date.now() - new Date(startedAt).getTime()) / 1000));
  const h = String(Math.floor(sec / 3600)).padStart(2, "0");
  const m = String(Math.floor((sec % 3600) / 60)).padStart(2, "0");
  const s = String(sec % 60).padStart(2, "0");
  return `${h}:${m}:${s}`;
}

function formatCoords(lat, lon) {
  return `${Math.abs(lat).toFixed(2)}° ${lat >= 0 ? "N" : "S"}, ${Math.abs(lon).toFixed(2)}° ${lon >= 0 ? "E" : "W"}`;
}

function formatSpeed(bps) {
  const n = Number(bps || 0);
  const unit = getSpeedUnit();
  if (unit === "bytes") {
    if (!Number.isFinite(n) || n <= 0) return "0 КБ/с";
    if (n < 1024) return `${Math.round(n)} Б/с`;
    const kb = n / 1024;
    if (kb < 1024) return `${Math.round(kb)} КБ/с`;
    const mb = kb / 1024;
    if (mb < 1024) return `${mb.toFixed(1)} МБ/с`;
    return `${(mb / 1024).toFixed(2)} ГБ/с`;
  }
  if (!Number.isFinite(n) || n <= 0) return "0 Кбит/с";
  const kbps = (n * 8) / 1000;
  if (kbps < 1000) return `${Math.round(kbps)} Кбит/с`;
  if (kbps < 1000000) return `${(kbps / 1000).toFixed(1)} Мбит/с`;
  return `${(kbps / 1000000).toFixed(2)} Гбит/с`;
}

function bytes(value) {
  if (!Number.isFinite(value)) return "—";
  for (const unit of ["Б","КБ","МБ","ГБ","ТБ"]) {
    if (value < 1024 || unit === "ТБ") return value.toLocaleString("ru",{maximumFractionDigits:1})+" "+unit;
    value /= 1024;
  }
}

function table(headers, rows) {
  const head = element("thead");
  head.append(children(element("tr"),...headers.map(label => element("th",label))));
  const body = element("tbody");
  for (const row of rows) {
    body.append(children(element("tr"),...row.map(value =>
      value instanceof HTMLElement ? children(element("td"),value) : element("td",value))));
  }
  if (!rows.length) {
    const empty = element("td","Нет записей","empty");
    empty.colSpan = headers.length;
    body.append(children(element("tr"),empty));
  }
  return children(element("table"),head,body);
}

async function download(doc) {
  const blob = new Blob([doc.text || ""], {type: "text/plain;charset=utf-8"});
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = doc.name || "export.txt";
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
