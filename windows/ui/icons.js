"use strict";

const groupIconLabels = {
  globe: "Общее",
  google: "Google",
  gemini: "Gemini",
  youtube: "YouTube",
  telegram: "Telegram",
  discord: "Discord",
  openai: "ChatGPT / AI",
  steam: "Steam",
  spotify: "Spotify",
  github: "GitHub",
  bank: "Банки",
  video: "Видео",
  music: "Музыка",
  game: "Игры",
  chat: "Мессенджеры",
  social: "Соцсети",
  mail: "Почта",
  shop: "Магазины",
  cloud: "Облако",
  work: "Работа",
  shield: "Защита"
};

function resolveGroupIconKey(g) {
  const raw = (g?.icon || "").toLowerCase();
  if (raw && raw !== "globe" && groupIconLabels[raw]) return raw;
  const name = (g?.name || "").toLowerCase();
  if (name.includes("gemini")) return "gemini";
  if (name.includes("youtube") || name.includes("ютуб")) return "youtube";
  if (name.includes("telegram") || name.includes("телеграм") || name.includes("tg")) return "telegram";
  if (name.includes("discord") || name.includes("дискорд")) return "discord";
  if (name.includes("openai") || name.includes("chatgpt") || name.includes("gpt") || name.includes("claude")) return "openai";
  if (name.includes("steam") || name.includes("стим")) return "steam";
  if (name.includes("spotify")) return "spotify";
  if (name.includes("github")) return "github";
  if (name.includes("google") || name.includes("гугл")) return "google";
  if (name.includes("банк") || name.includes("bank") || name.includes("сбер") || name.includes("тиньк") || name.includes("альфа")) return "bank";
  return groupIconLabels[raw] ? raw : "globe";
}

function groupIconSvg(key) {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("class", "rg-icon-svg");
  svg.setAttribute("width", "16");
  svg.setAttribute("height", "16");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("aria-hidden", "true");
  const mk = (tag, attrs) => {
    const el = document.createElementNS(ns, tag);
    for (const [k, v] of Object.entries(attrs)) el.setAttribute(k, String(v));
    return el;
  };
  if (key === "google") {
    const uid = Math.random().toString(36).slice(2, 7);
    const clipId = "ggl-clip-" + uid;
    const rRed = "ggl-r-" + uid, rYel = "ggl-y-" + uid, rGrn = "ggl-g-" + uid;
    const defs = mk("defs", {});
    const cp = mk("clipPath", {id: clipId});
    cp.append(
      mk("path", {d: "M21.8 12.23c0-.7-.06-1.38-.18-2.03H12v3.84h5.5a4.7 4.7 0 0 1-2.04 3.08v2.56h3.3c1.93-1.78 3.04-4.4 3.04-7.45z"}),
      mk("path", {d: "M12 22c2.76 0 5.08-.91 6.77-2.47l-3.3-2.56c-.91.61-2.08.98-3.47.98-2.67 0-4.93-1.8-5.74-4.22H2.85v2.64A10 10 0 0 0 12 22z"}),
      mk("path", {d: "M6.26 13.73a6.03 6.03 0 0 1 0-3.46V7.63H2.85a10 10 0 0 0 0 8.74l3.41-2.64z"}),
      mk("path", {d: "M12 6.05c1.5 0 2.85.52 3.91 1.53l2.93-2.93C17.07 2.99 14.76 2 12 2a10 10 0 0 0-9.15 5.63l3.41 2.64C7.07 7.85 9.33 6.05 12 6.05z"})
    );
    const makeRad = (id, cx, cy, r, col) => {
      const g = mk("radialGradient", {id, cx, cy, r, gradientUnits: "userSpaceOnUse"});
      g.append(
        mk("stop", {offset: "0%", "stop-color": col, "stop-opacity": "1"}),
        mk("stop", {offset: "55%", "stop-color": col, "stop-opacity": "0.9"}),
        mk("stop", {offset: "100%", "stop-color": col, "stop-opacity": "0"})
      );
      return g;
    };
    defs.append(
      cp,
      makeRad(rRed, 11, 2.5, 11.5, "#EA4335"),
      makeRad(rGrn, 10.5, 22, 11.5, "#34A853"),
      makeRad(rYel, 2.5, 12.5, 10.5, "#FBBC05")
    );
    const grp = mk("g", {"clip-path": `url(#${clipId})`});
    grp.append(
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: "#4285F4"}),
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: `url(#${rRed})`}),
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: `url(#${rGrn})`}),
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: `url(#${rYel})`})
    );
    svg.append(defs, grp);
    return svg;
  }
  if (key === "gemini") {
    const uid = Math.random().toString(36).slice(2, 7);
    const clipId = "gem-clip-" + uid;
    const rRed = "gem-r-" + uid, rYel = "gem-y-" + uid, rGrn = "gem-g-" + uid;
    const defs = mk("defs", {});
    const cp = mk("clipPath", {id: clipId});
    cp.append(mk("path", {
      d: "M12 1C12 7.075 16.925 12 23 12C16.925 12 12 16.925 12 23C12 16.925 7.075 12 1 12C7.075 12 12 7.075 12 1Z"
    }));
    const makeRad = (id, cx, cy, r, col) => {
      const g = mk("radialGradient", {id, cx, cy, r, gradientUnits: "userSpaceOnUse"});
      g.append(
        mk("stop", {offset: "0%", "stop-color": col, "stop-opacity": "1"}),
        mk("stop", {offset: "48%", "stop-color": col, "stop-opacity": "0.85"}),
        mk("stop", {offset: "100%", "stop-color": col, "stop-opacity": "0"})
      );
      return g;
    };
    defs.append(
      cp,
      makeRad(rRed, 12, 2.5, 10.5, "#EA4335"),
      makeRad(rGrn, 12, 21.5, 10.5, "#34A853"),
      makeRad(rYel, 2.5, 12, 10.5, "#FBBC05")
    );
    const grp = mk("g", {"clip-path": `url(#${clipId})`});
    grp.append(
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: "#3186FF"}),
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: `url(#${rRed})`}),
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: `url(#${rGrn})`}),
      mk("rect", {x: 0, y: 0, width: 24, height: 24, fill: `url(#${rYel})`})
    );
    svg.append(defs, grp);
    return svg;
  }
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", "1.8");
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  switch (key) {
    case "bank":
      svg.append(
        mk("path", {d: "M3 10h18M5 10v8M9 10v8M15 10v8M19 10v8M2 20h20M12 3l9 5H3l9-5z"})
      );
      break;
    case "video":
      svg.append(
        mk("rect", {x: 2, y: 4, width: 20, height: 16, rx: 3}),
        mk("polygon", {points: "10 8.5 16 12 10 15.5", fill: "currentColor", stroke: "none"})
      );
      break;
    case "work":
      svg.append(
        mk("rect", {x: 3, y: 7, width: 18, height: 13, rx: 2}),
        mk("path", {d: "M8 7V5a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2M3 12h18"})
      );
      break;
    case "game":
      svg.append(
        mk("rect", {x: 2, y: 6, width: 20, height: 12, rx: 4}),
        mk("path", {d: "M6 12h4M8 10v4"}),
        mk("circle", {cx: 15.5, cy: 11, r: 0.9, fill: "currentColor"}),
        mk("circle", {cx: 17.5, cy: 13, r: 0.9, fill: "currentColor"})
      );
      break;
    case "chat":
      svg.append(
        mk("path", {d: "M21 11.5a8.38 8.38 0 0 1-.9 3.8 8.5 8.5 0 0 1-7.6 4.7 8.38 8.38 0 0 1-3.8-.9L3 21l1.9-5.7a8.38 8.38 0 0 1-.9-3.8 8.5 8.5 0 0 1 4.7-7.6 8.38 8.38 0 0 1 3.8-.9h.5a8.48 8.48 0 0 1 8 8v.5z"})
      );
      break;
    case "youtube":
      svg.append(
        mk("rect", {x: 2.5, y: 5, width: 19, height: 14, rx: 4, fill: "#FF0000", stroke: "none"}),
        mk("polygon", {points: "10,9 16,12 10,15", fill: "#FFFFFF", stroke: "none"})
      );
      break;
    case "telegram":
      svg.append(
        mk("circle", {cx: 12, cy: 12, r: 10, fill: "#2AABEE", stroke: "none"}),
        mk("path", {d: "M16.8 7.8L6.4 11.8c-.7.3-.7.8-.1 1l2.7.8 6.2-3.9c.3-.2.6-.1.3.2l-5 4.5-.2 2.9c.3 0 .4-.1.6-.3l1.4-1.4 2.9 2.1c.5.3.9.1 1-.5l1.8-8.6c.2-.7-.3-1.1-1.2-.8z", fill: "#FFFFFF", stroke: "none"})
      );
      break;
    case "discord":
      svg.append(
        mk("rect", {x: 2.5, y: 4.5, width: 19, height: 15, rx: 5, fill: "#5865F2", stroke: "none"}),
        mk("circle", {cx: 9.2, cy: 12.2, r: 1.6, fill: "#FFFFFF", stroke: "none"}),
        mk("circle", {cx: 14.8, cy: 12.2, r: 1.6, fill: "#FFFFFF", stroke: "none"})
      );
      break;
    case "openai":
      svg.append(
        mk("circle", {cx: 12, cy: 12, r: 9}),
        mk("path", {d: "M12 6v12M6.8 9l10.4 6M17.2 9L6.8 15"})
      );
      break;
    case "steam":
      svg.append(
        mk("circle", {cx: 12, cy: 12, r: 9.5, fill: "#1B2838", stroke: "none"}),
        mk("circle", {cx: 14.5, cy: 9.5, r: 2.8, fill: "none", stroke: "#FFFFFF", "stroke-width": 1.6}),
        mk("circle", {cx: 8.8, cy: 14.8, r: 2, fill: "none", stroke: "#FFFFFF", "stroke-width": 1.6}),
        mk("line", {x1: 10.3, y1: 13.5, x2: 12.4, y2: 11.4, stroke: "#FFFFFF", "stroke-width": 1.6})
      );
      break;
    case "spotify":
      svg.append(
        mk("circle", {cx: 12, cy: 12, r: 9.5, fill: "#1DB954", stroke: "none"}),
        mk("path", {d: "M7.5 9.8c2.8-.8 6.4-.6 9 .7M8.2 12.6c2.3-.6 5.2-.4 7.3.6M9 15.2c1.8-.4 4-.3 5.7.5", fill: "none", stroke: "#FFFFFF", "stroke-width": 1.5})
      );
      break;
    case "github":
      svg.append(
        mk("path", {d: "M12 2.5a9.5 9.5 0 0 0-3 18.5c.5.1.7-.2.7-.5v-1.7c-2.8.6-3.4-1.2-3.4-1.2-.5-1.1-1.1-1.4-1.1-1.4-.9-.6.1-.6.1-.6 1 .1 1.5 1 1.5 1 .9 1.5 2.3 1.1 2.9.8.1-.6.3-1.1.6-1.3-2.2-.3-4.6-1.1-4.6-5 0-1.1.4-2 1-2.7-.1-.3-.4-1.3.1-2.6 0 0 .8-.3 2.7 1a9.4 9.4 0 0 1 5 0c1.9-1.3 2.7-1 2.7-1 .5 1.3.2 2.3.1 2.6.6.7 1 1.6 1 2.7 0 3.9-2.4 4.7-4.6 5 .4.3.7.9.7 1.9v2.8c0 .3.2.6.7.5A9.5 9.5 0 0 0 12 2.5z", fill: "currentColor", stroke: "none"})
      );
      break;
    case "music":
      svg.append(
        mk("path", {d: "M9 18V6l11-2v12"}),
        mk("circle", {cx: 6.5, cy: 18, r: 2.5}),
        mk("circle", {cx: 17.5, cy: 16, r: 2.5})
      );
      break;
    case "social":
      svg.append(
        mk("circle", {cx: 18, cy: 5.5, r: 2.5}),
        mk("circle", {cx: 6, cy: 12, r: 2.5}),
        mk("circle", {cx: 18, cy: 18.5, r: 2.5}),
        mk("line", {x1: 8.2, y1: 10.8, x2: 15.8, y2: 6.7}),
        mk("line", {x1: 8.2, y1: 13.2, x2: 15.8, y2: 17.3})
      );
      break;
    case "mail":
      svg.append(
        mk("rect", {x: 3, y: 5, width: 18, height: 14, rx: 2.5}),
        mk("path", {d: "M4 7l8 6 8-6"})
      );
      break;
    case "shop":
      svg.append(
        mk("path", {d: "M6 8h12l-1 12H7L6 8z"}),
        mk("path", {d: "M9 8V6a3 3 0 0 1 6 0v2"})
      );
      break;
    case "cloud":
      svg.append(mk("path", {d: "M6.5 18h11a4 4 0 0 0 .8-7.9A5.5 5.5 0 0 0 7.6 8.5 4.2 4.2 0 0 0 6.5 18z"}));
      break;
    case "shield":
      svg.append(mk("path", {d: "M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"}));
      break;
    default:
      svg.append(
        mk("circle", {cx: 12, cy: 12, r: 9}),
        mk("path", {d: "M3.6 9h16.8M3.6 15h16.8M12 3a13 13 0 0 1 0 18M12 3a13 13 0 0 0 0 18"})
      );
      break;
  }
  return svg;
}

function boltSvgIcon() {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("width", "13");
  svg.setAttribute("height", "13");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", "2");
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  svg.setAttribute("aria-hidden", "true");
  const poly = document.createElementNS(ns, "polygon");
  poly.setAttribute("points", "13 2 3 14 12 14 11 22 21 10 12 10 13 2");
  svg.append(poly);
  return svg;
}

function plusSvgIcon() {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("width", "14");
  svg.setAttribute("height", "14");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", "2.2");
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  svg.setAttribute("aria-hidden", "true");
  const path = document.createElementNS(ns, "path");
  path.setAttribute("d", "M12 5v14M5 12h14");
  svg.append(path);
  return svg;
}

function trashSvgIcon() {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("width", "14");
  svg.setAttribute("height", "14");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", "1.9");
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  svg.setAttribute("aria-hidden", "true");
  const mk = (tag, attrs) => {
    const el = document.createElementNS(ns, tag);
    for (const [k, v] of Object.entries(attrs)) el.setAttribute(k, String(v));
    return el;
  };
  svg.append(
    mk("polyline", {points: "3 6 5 6 21 6"}),
    mk("path", {d: "M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6"}),
    mk("path", {d: "M10 11v6"}),
    mk("path", {d: "M14 11v6"}),
    mk("path", {d: "M9 6V4a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2"})
  );
  return svg;
}

function iconPicker(initial = "globe") {
  const wrap = element("div", undefined, "icon-dropdown");
  let currentVal = groupIconLabels[initial] ? initial : "globe";
  let hoverVal = "";

  const previewIcon = element("span", undefined, "icon-dd-ico");
  const previewLabel = element("span", groupIconLabels[currentVal], "icon-dd-label");
  const head = children(
    element("div", undefined, "icon-picker-head"),
    previewIcon,
    previewLabel
  );
  const grid = element("div", undefined, "icon-picker-grid");
  grid.setAttribute("role", "listbox");
  grid.setAttribute("aria-label", "Выбор иконки");

  function syncPicker() {
    const shownKey = hoverVal || currentVal;
    previewIcon.replaceChildren(groupIconSvg(shownKey));
    previewLabel.textContent = groupIconLabels[shownKey] || "Общее";
    for (const item of grid.querySelectorAll(".icon-dd-item")) {
      const active = item.dataset.key === currentVal;
      item.classList.toggle("active", active);
      item.setAttribute("aria-selected", String(active));
    }
  }

  Object.defineProperty(wrap, "value", {
    get() { return currentVal; },
    set(v) {
      currentVal = groupIconLabels[v] ? v : "globe";
      syncPicker();
    }
  });

  for (const [key, label] of Object.entries(groupIconLabels)) {
    const item = children(
      element("button", undefined, "icon-dd-item" + (key === currentVal ? " active" : "")),
      groupIconSvg(key)
    );
    item.type = "button";
    item.dataset.key = key;
    item.title = label;
    item.setAttribute("aria-label", label);
    item.setAttribute("role", "option");
    item.setAttribute("aria-selected", String(key === currentVal));
    item.addEventListener("pointerenter", () => {
      hoverVal = key;
      syncPicker();
    });
    item.addEventListener("focus", () => {
      hoverVal = key;
      syncPicker();
    });
    item.addEventListener("click", () => {
      currentVal = key;
      hoverVal = "";
      syncPicker();
    });
    grid.append(item);
  }
  grid.addEventListener("pointerleave", () => {
    hoverVal = "";
    syncPicker();
  });
  grid.addEventListener("focusout", (e) => {
    if (!grid.contains(e.relatedTarget)) {
      hoverVal = "";
      syncPicker();
    }
  });

  const box = children(element("div", undefined, "icon-picker-box"), head, grid);
  syncPicker();
  wrap.append(box);
  return wrap;
}

const appIconPaths = {
  dark: "/icon.svg",
  light: "/icon-light.svg",
  blue: "/icon-blue.svg",
  metal: "/icon-metal.svg"
};
const RIFT_GLYPH_PATH = "M19.2 13.5H31.8C39.6 13.5 44.8 18.2 44.8 24.7C44.8 29.4 41.8 32.9 36.2 34.1Q34.8 34.4 35.8 35.4L41.8 41.4V40.2A1.4 1.4 0 0 1 43.2 38.8H45.4A1.4 1.4 0 0 1 46.8 40.2V49A1.5 1.5 0 0 1 45.3 50.5H36.4A1.4 1.4 0 0 1 35 49.1V47A1.4 1.4 0 0 1 36.4 45.6H38.6L27.9 34.9C26.7 33.7 26.8 31.7 28.1 30.6C29 29.8 30.2 29.8 32 29.8C36.4 29.8 39.5 27.7 39.5 24.5C39.5 21.1 36.6 18.8 31.6 18.8H23V49.1A1.4 1.4 0 0 1 21.6 50.5H18.9A1.4 1.4 0 0 1 17.5 49.1V15.2A1.7 1.7 0 0 1 19.2 13.5Z";
const RIFT_ICON_THEMES = {
  dark: {
    grad: ["#232325", "#19191b", "#141415"],
    gradPts: [8, 4, 56, 60],
    gradOffsets: ["0%", "52%", "100%"],
    glyph: "#ededed",
    border: "#ededed",
    borderOpacity: "0.14",
    borderWidth: "1.2"
  },
  light: {
    grad: ["#ffffff", "#f1f5f9", "#dde6f2"],
    gradPts: [8, 4, 56, 60],
    gradOffsets: ["0%", "55%", "100%"],
    glyph: "#0f172a",
    border: "#cbd5e1",
    borderOpacity: "1",
    borderWidth: "1.4"
  },
  blue: {
    grad: ["#3b82f6", "#2563eb", "#1d4ed8"],
    gradPts: [8, 4, 56, 60],
    gradOffsets: ["0%", "55%", "100%"],
    glyph: "#ffffff",
    border: "#93c5fd",
    borderOpacity: "0.38",
    borderWidth: "1.2"
  },
  metal: {
    grad: ["#94a3b8", "#475569", "#1e293b"],
    gradPts: [6, 4, 58, 60],
    gradOffsets: ["0%", "45%", "100%"],
    glyph: "#f8fafc",
    border: "#cbd5e1",
    borderOpacity: "0.65",
    borderWidth: "1.4"
  }
};
let riftIconUid = 0;

function createRiftLogoSvg(key, size = 32) {
  const k = RIFT_ICON_THEMES[key] ? key : "dark";
  const cfg = RIFT_ICON_THEMES[k];
  const uid = ++riftIconUid;
  const bgId = `rift-bg-${k}-${uid}`;
  const clipId = `rift-clip-${k}-${uid}`;
  const ns = "http://www.w3.org/2000/svg";
  const el = (tag, attrs) => {
    const node = document.createElementNS(ns, tag);
    for (const [attr, val] of Object.entries(attrs)) node.setAttribute(attr, String(val));
    return node;
  };
  const svg = el("svg", {
    xmlns: ns,
    viewBox: "0 0 64 64",
    width: size,
    height: size,
    "aria-hidden": "true",
    focusable: "false"
  });
  const defs = el("defs", {});
  const grad = el("linearGradient", {
    id: bgId,
    x1: cfg.gradPts[0],
    y1: cfg.gradPts[1],
    x2: cfg.gradPts[2],
    y2: cfg.gradPts[3],
    gradientUnits: "userSpaceOnUse"
  });
  cfg.grad.forEach((color, idx) => {
    grad.append(el("stop", {offset: cfg.gradOffsets[idx], "stop-color": color}));
  });
  const clip = el("clipPath", {id: clipId});
  clip.append(el("rect", {width: 64, height: 64, rx: 15}));
  defs.append(grad, clip);
  svg.append(defs);

  const g = el("g", {"clip-path": `url(#${clipId})`});
  g.append(el("rect", {width: 64, height: 64, fill: `url(#${bgId})`}));
  g.append(el("path", {fill: cfg.glyph, d: RIFT_GLYPH_PATH}));
  svg.append(g);

  const pad = cfg.borderWidth === "1.4" ? 0.7 : 0.6;
  const rx = cfg.borderWidth === "1.4" ? 14.3 : 14.4;
  svg.append(el("rect", {
    x: pad,
    y: pad,
    width: (64 - pad * 2).toFixed(1),
    height: (64 - pad * 2).toFixed(1),
    rx,
    fill: "none",
    stroke: cfg.border,
    "stroke-opacity": cfg.borderOpacity,
    "stroke-width": cfg.borderWidth
  }));
  return svg;
}

function applyAppIcon(key) {
  const k = appIconPaths[key] ? key : "dark";
  const path = appIconPaths[k];
  let slot = document.querySelector(".brand-logo");
  if (slot) {
    if (slot.tagName === "IMG") {
      const wrap = document.createElement("span");
      wrap.className = "brand-logo";
      wrap.setAttribute("aria-hidden", "true");
      slot.replaceWith(wrap);
      slot = wrap;
    }
    if (slot.dataset.iconKey !== k || !slot.querySelector("svg")) {
      slot.dataset.iconKey = k;
      slot.replaceChildren(createRiftLogoSvg(k, 30));
    }
  }
  const svgLink = document.querySelector('link[rel="icon"][type="image/svg+xml"]');
  if (svgLink && svgLink.getAttribute("href") !== path) svgLink.setAttribute("href", path);
  // Keep Chromium/Edge tab & app window favicon synced with the chosen SVG icon
  for (const extra of document.querySelectorAll('link[rel="icon"]:not([type="image/svg+xml"])')) {
    extra.remove();
  }
}

function searchSvgIcon() {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", "1.75");
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  svg.setAttribute("aria-hidden", "true");
  const c = document.createElementNS(ns, "circle");
  c.setAttribute("cx", "11");
  c.setAttribute("cy", "11");
  c.setAttribute("r", "7");
  const l = document.createElementNS(ns, "line");
  l.setAttribute("x1", "21");
  l.setAttribute("y1", "21");
  l.setAttribute("x2", "16.65");
  l.setAttribute("y2", "16.65");
  svg.append(c, l);
  return svg;
}

function themeSvgIcon(isDark) {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("width", "16");
  svg.setAttribute("height", "16");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", "1.8");
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  svg.setAttribute("aria-hidden", "true");
  const mk = (tag, attrs) => {
    const el = document.createElementNS(ns, tag);
    for (const [k, v] of Object.entries(attrs)) el.setAttribute(k, String(v));
    return el;
  };
  if (isDark) {
    svg.append(
      mk("circle", {cx: 12, cy: 12, r: 4}),
      mk("line", {x1: 12, y1: 2, x2: 12, y2: 5}),
      mk("line", {x1: 12, y1: 19, x2: 12, y2: 22}),
      mk("line", {x1: 4.93, y1: 4.93, x2: 7.05, y2: 7.05}),
      mk("line", {x1: 16.95, y1: 16.95, x2: 19.07, y2: 19.07}),
      mk("line", {x1: 2, y1: 12, x2: 5, y2: 12}),
      mk("line", {x1: 19, y1: 12, x2: 22, y2: 12}),
      mk("line", {x1: 4.93, y1: 19.07, x2: 7.05, y2: 16.95}),
      mk("line", {x1: 16.95, y1: 7.05, x2: 19.07, y2: 4.93})
    );
  } else {
    svg.append(mk("path", {d: "M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"}));
  }
  return svg;
}
