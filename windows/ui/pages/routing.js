"use strict";

function policyOptions() {
  const routes = {DIRECT: "Напрямую (DIRECT)", PROXY: "Основной сервер (PROXY)", REJECT: "Блокировать (REJECT)"};
  for (const group of model.groups || []) routes[group.name] = "Группа: " + group.name;
  for (const p of model.settings?.profiles || []) {
    if (p.name && !routes[p.name]) routes[p.name] = "Сервер: " + p.name;
  }
  return routes;
}

function quickRule(domain) {
  const policy = select(policyOptions(),"DIRECT");
  const host = input("text","example.com",domain);
  dialog("Создать правило", [["Домен",host],["Политика",policy]],() =>
    act({action:"quick-rule",text:host.value.trim()+"\n"+policy.value},
      current.running ? "Правило добавлено. Переподключитесь для применения" : "Правило добавлено"));
}

function ruleGroupDialog(existing) {
  const name = input("text","Например: Банки", existing ? existing.name : "");
  const policy = select(policyOptions(), existing ? existing.policy : "DIRECT");
  const icon = iconPicker(existing ? resolveGroupIconKey(existing) : "globe");
  const rulesText = element("textarea");
  rulesText.rows = 4;
  rulesText.placeholder = "По одному правилу на строку, например:\ntbank.ru\nDOMAIN-SUFFIX,sberbank.ru\nGEOIP,RU,no-resolve";
  if (existing && existing.rules) {
    rulesText.value = existing.rules.map(r => r.extra ? `${r.kind},${r.value},${r.extra}` : `${r.kind},${r.value}`).join("\n");
  }
  dialog(existing ? "Изменить группу правил" : "Новая группа правил", [
    ["Название группы", name],
    ["Куда направлять (политика / группа)", policy],
    ["Иконка", icon],
    ["Домены и правила", rulesText]
  ], () => {
    const entries = rulesText.value.split(/\r?\n/).map(s => s.trim()).filter(Boolean).map(line => {
      const parts = line.split(",").map(s => s.trim()).filter(Boolean);
      if (parts.length === 1) return {kind: "DOMAIN-SUFFIX", value: parts[0]};
      return {kind: parts[0].toUpperCase(), value: parts[1], extra: parts.slice(2).join(",")};
    });
    return act({
      action: "save-rule-group",
      ruleGroup: {
        original: existing ? existing.name : "",
        name: name.value.trim(),
        policy: policy.value,
        enabled: existing ? existing.enabled : true,
        icon: icon.value,
        rules: entries
      }
    }, res => res.reloaded ? "Группа сохранена и применена" : "Группа сохранена");
  });
}

function manualRuleDialog(targetGroup) {
  const kind = select({
    "DOMAIN-SUFFIX": "DOMAIN-SUFFIX (домен и поддомены)",
    "DOMAIN": "DOMAIN (точный домен)",
    "DOMAIN-KEYWORD": "DOMAIN-KEYWORD (ключевое слово)",
    "DOMAIN-REGEX": "DOMAIN-REGEX (регулярное выражение)",
    "GEOSITE": "GEOSITE (категория сайтов: youtube, category-ru, openai, discord)",
    "IP-CIDR": "IP-CIDR (IP или подсеть)",
    "GEOIP": "GEOIP (код страны, напр. RU)",
    "IP-ASN": "IP-ASN (номер AS, напр. AS13335)",
    "PROCESS-NAME": "PROCESS-NAME (процесс, напр. chrome.exe)",
    "RULE-SET": "RULE-SET (ссылка на список)"
  }, "DOMAIN-SUFFIX");
  const val = input("text", "tbank.ru или RU или 10.0.0.0/8");
  const extra = input("text", "no-resolve (необязательно)");
  const fields = [["Тип правила", kind], ["Значение", val], ["Дополнительно", extra]];
  let policy;
  if (!targetGroup) {
    policy = select(policyOptions(), "DIRECT");
    fields.push(["Политика / Прокси-группа", policy]);
  }
  dialog(targetGroup ? `Добавить правило в «${targetGroup.name}»` : "Добавить правило вручную", fields, () => {
    const entry = {kind: kind.value, value: val.value.trim(), extra: extra.value.trim()};
    if (targetGroup) {
      return act({
        action: "add-rules-to-group",
        ruleGroup: {name: targetGroup.name, policy: targetGroup.policy, icon: targetGroup.icon},
        entries: [entry]
      }, res => res.reloaded ? "Правило добавлено и применено" : "Правило добавлено");
    }
    entry.policy = policy.value;
    return act({action: "add-manual-rule", ruleEntry: entry},
      res => res.reloaded ? "Правило добавлено и применено" : "Правило добавлено");
  });
}

function addSelectedFromLogsDialog() {
  const entries = [...selectedRecRules.values()];
  if (!entries.length) {
    notify("Отметьте хотя бы один домен галочкой", true);
    return;
  }
  const existingGroups = model.ruleGroups || [];
  const modeOpts = {"__new__": "+ Создать новую группу"};
  for (const g of existingGroups) modeOpts[g.name] = `${g.name} → ${g.policy}`;
  const target = select(modeOpts, existingGroups.length ? existingGroups[0].name : "__new__");
  const newName = input("text", "Например: Банки");
  const newPolicy = select(policyOptions(), "DIRECT");
  const newIcon = iconPicker("bank");
  const syncVisibility = () => {
    const isNew = target.value === "__new__";
    newName.parentElement.hidden = !isNew;
    newPolicy.parentElement.hidden = !isNew;
    newIcon.parentElement.hidden = !isNew;
  };
  target.addEventListener("change", syncVisibility);
  dialog(`Добавить выбранные (${entries.length}) в группу`, [
    ["Группа правил", target],
    ["Название новой группы", newName],
    ["Политика новой группы", newPolicy],
    ["Иконка", newIcon]
  ], async () => {
    const isNew = target.value === "__new__";
    const groupName = isNew ? newName.value.trim() : target.value;
    if (!groupName) throw new Error("Укажите название группы");
    const res = await act({
      action: "add-rules-to-group",
      ruleGroup: {name: groupName, policy: newPolicy.value, icon: newIcon.value},
      entries
    }, r => `Добавлено правил: ${r.added}` + (r.reloaded ? " · применено" : ""));
    selectedRecRules.clear();
    return res;
  }, "Добавить");
  syncVisibility();
}

let pulseRafId = 0;

function stopRoutingPulses() {
  if (pulseRafId) {
    cancelAnimationFrame(pulseRafId);
    pulseRafId = 0;
  }
}

function finalPolicyFromRules() {
  return model.defaultPolicy || model.settings?.routing?.defaultPolicy || "PROXY";
}

function buildRoutingDiagram(groups) {
  stopRoutingPulses();
  const finalPol = finalPolicyFromRules();
  const shown = (groups || []).slice(0, 5);
  const nodes = [
    ...shown,
    {name: "Остальной трафик", policy: finalPol === "PROXY" ? "VPN · PROXY" : finalPol, enabled: true, isDefault: true}
  ];
  const height = Math.max(150, nodes.length * 44 + 24);
  const midY = Math.round(height / 2);
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("class", "routing-svg");
  svg.setAttribute("viewBox", `0 0 720 ${height}`);
  const running = Boolean(current.running);
  const dark = document.documentElement.dataset.theme === "dark";
  const boxFill = dark ? "#131720" : "#f7f8fb";
  const boxStroke = dark ? "rgba(255, 255, 255, 0.14)" : "rgba(15, 23, 42, 0.12)";
  const txtMain = dark ? "#f3f5f8" : "#0f172a";
  const txtSub = dark ? "#adb6c8" : "#566074";
  const coreFill = dark ? "#f4f5f7" : "#111318";
  const coreTxt = dark ? "#0a0b0e" : "#ffffff";
  const coreSubTxt = dark ? "#566074" : "#9ca3af";
  const accent = dark ? "#3b82f6" : "#2563eb";
  const directColor = dark ? "#6b7280" : "#848e9f";

  const mk = (tag, attrs, text) => {
    const el = document.createElementNS(ns, tag);
    for (const [k, v] of Object.entries(attrs || {})) el.setAttribute(k, String(v));
    if (text !== undefined) el.textContent = text;
    return el;
  };

  // Input arc
  const inPath = mk("path", {
    class: "route-arc " + (running ? "active-blue" : "inactive"),
    d: `M 116 ${midY} C 168 ${midY}, 190 ${midY}, 240 ${midY}`
  });
  svg.append(inPath);

  const pulseSpecs = [{path: inPath, active: running, direct: false, speed: 0.0085, t: 0.0}];

  nodes.forEach((g, idx) => {
    const y = 26 + idx * 44;
    const isDirect = String(g.policy).toUpperCase() === "DIRECT";
    const active = running && g.enabled;
    const cls = !active ? "inactive" : (isDirect ? "active-direct" : "active-blue");
    const arcPath = mk("path", {
      class: "route-arc " + cls,
      d: `M 352 ${midY} C 425 ${midY}, 440 ${y}, 500 ${y}`
    });
    svg.append(arcPath);
    pulseSpecs.push({path: arcPath, active, direct: isDirect, speed: 0.0055, t: ((idx + 1) * 0.19) % 1});
  });

  // Animated Data Pulses Layer
  const pulseLayer = mk("g", {id: "pulseLayer"});
  svg.append(pulseLayer);

  nodes.forEach((g, idx) => {
    const y = 26 + idx * 44;
    const isDirect = String(g.policy).toUpperCase() === "DIRECT";
    const grp = mk("g", {transform: `translate(500, ${y - 17})`, opacity: g.enabled ? "1" : "0.45"});
    grp.append(
      mk("rect", {width: 212, height: 34, rx: 17, fill: boxFill, stroke: g.isDefault ? accent : boxStroke, "stroke-width": 1}),
      mk("circle", {cx: 16, cy: 17, r: 4.5, fill: isDirect ? directColor : accent}),
      mk("text", {x: 28, y: 21, "font-size": 12, "font-weight": 500, fill: txtMain}, g.name.slice(0, 16)),
      mk("text", {x: 200, y: 21, "text-anchor": "end", "font-size": 11, fill: txtSub}, String(g.policy).slice(0, 14))
    );
    svg.append(grp);
  });

  // Source box
  const src = mk("g", {transform: `translate(6, ${midY - 25})`});
  src.append(
    mk("rect", {width: 110, height: 50, rx: 14, fill: boxFill, stroke: boxStroke, "stroke-width": 1}),
    mk("text", {x: 55, y: 22, "text-anchor": "middle", "font-size": 12, "font-weight": 600, fill: txtMain}, "Устройство"),
    mk("text", {x: 55, y: 38, "text-anchor": "middle", "font-size": 11, fill: txtSub}, "Весь трафик")
  );
  svg.append(src);

  // Core box
  const core = mk("g", {transform: `translate(240, ${midY - 32})`});
  core.append(
    mk("rect", {width: 112, height: 64, rx: 18, fill: coreFill}),
    mk("circle", {cx: 56, cy: 22, r: 9, fill: "none", stroke: accent, "stroke-width": 1.5, "stroke-dasharray": "3 2"}),
    mk("circle", {cx: 56, cy: 22, r: 3.2, fill: accent}),
    mk("text", {x: 56, y: 46, "text-anchor": "middle", "font-size": 12, "font-weight": 600, fill: coreTxt}, "Rift"),
    mk("text", {x: 56, y: 58, "text-anchor": "middle", "font-size": 10, fill: coreSubTxt}, "sing-box")
  );
  svg.append(core);

  const reduced = prefersReducedMotion();
  const dots = pulseSpecs.map(spec => {
    const c = mk("circle", {r: 3.3, class: spec.direct ? "route-pulse direct" : "route-pulse"});
    c.style.opacity = (!reduced && spec.active) ? "0.92" : "0";
    pulseLayer.append(c);
    return {...spec, el: c};
  });

  function animatePulses() {
    if (!svg.isConnected || prefersReducedMotion()) {
      pulseRafId = 0;
      return;
    }
    for (const d of dots) {
      if (!d.active) {
        d.el.style.opacity = "0";
        continue;
      }
      d.el.style.opacity = "0.92";
      d.t = (d.t + d.speed) % 1;
      try {
        const len = d.path.getTotalLength();
        const pt = d.path.getPointAtLength(d.t * len);
        d.el.setAttribute("cx", pt.x);
        d.el.setAttribute("cy", pt.y);
      } catch {}
    }
    pulseRafId = requestAnimationFrame(animatePulses);
  }
  if (running && !reduced) {
    pulseRafId = requestAnimationFrame(animatePulses);
  }

  const legend = children(element("div", undefined, "diagram-legend"),
    children(element("span", undefined, "legend-item"), element("span", undefined, "legend-dot blue"), document.createTextNode("Туннель / Прокси")),
    children(element("span", undefined, "legend-item"), element("span", undefined, "legend-dot gray"), document.createTextNode("Напрямую")));
  return children(element("section", undefined, "diagram-panel"),
    children(element("div", undefined, "diagram-head"), element("span", "Схема разделения трафика", "diagram-label"), legend),
    svg);
}

function routing() {
  const groups = model.ruleGroups || model.settings?.routing?.groups || [];
  const diagram = buildRoutingDiagram(groups);
  const groupNodes = groups.map(g => {
    const isOpen = expandedRuleGroups.has(g.name);
    const card = element("div", undefined, "rg-card" + (g.enabled ? "" : " disabled"));
    const title = children(element("div", undefined, "rg-title"),
      element("span", isOpen ? "▾" : "▸", "rg-chev"),
      groupIconSvg(resolveGroupIconKey(g)),
      element("span", g.name),
      element("span", pluralRu((g.rules || []).length, "правило", "правила", "правил"), "rg-count"));
    title.addEventListener("click", () => {
      if (isOpen) expandedRuleGroups.delete(g.name);
      else expandedRuleGroups.add(g.name);
      render();
    });
    const polSel = select(policyOptions(), g.policy, value => run({
      action: "save-rule-group",
      ruleGroup: {original: g.name, name: g.name, policy: value, enabled: g.enabled, icon: g.icon, rules: g.rules}
    }, "Политика группы обновлена"));
    const toggle = element("button", undefined, "pill-switch");
    toggle.type = "button";
    toggle.setAttribute("role", "switch");
    toggle.setAttribute("aria-checked", String(Boolean(g.enabled)));
    toggle.title = "Включить / выключить группу";
    toggle.addEventListener("click", () => {
      g.enabled = !g.enabled;
      toggle.setAttribute("aria-checked", String(g.enabled));
      card.classList.toggle("disabled", !g.enabled);
      const prevTimer = toggleDebounceTimers.get(g.name);
      if (prevTimer) clearTimeout(prevTimer);
      const timer = setTimeout(() => {
        toggleDebounceTimers.delete(g.name);
        run({action: "toggle-rule-group", name: g.name, enabled: g.enabled},
          g.enabled ? `Группа «${g.name}» включена` : `Группа «${g.name}» выключена`);
      }, 450);
      toggleDebounceTimers.set(g.name, timer);
    });
    const actions = children(element("div", undefined, "actions"),
      polSel,
      button("+ Правило", () => manualRuleDialog(g)),
      button("Изменить", () => ruleGroupDialog(g)),
      button("×", () => run({action: "delete-rule-group", name: g.name}, "Группа удалена"), "icon"),
      toggle);
    card.append(children(element("div", undefined, "rg-head"), title, actions));
    if (isOpen) {
      const list = element("div", undefined, "rg-rules");
      if (!(g.rules || []).length) {
        list.append(element("small", "В группе пока нет правил. Нажмите «+ Правило» или добавьте домены из логов.", "muted"));
      }
      for (const r of g.rules || []) {
        const text = r.extra ? `${r.kind},${r.value},${r.extra}` : `${r.kind},${r.value}`;
        const row = children(element("div", undefined, "rg-rule-row"),
          element("span", text, "rg-rule-code"),
          button("×", () => {
            const nextRules = (g.rules || []).filter(item => item !== r);
            run({
              action: "save-rule-group",
              ruleGroup: {original: g.name, name: g.name, policy: g.policy, enabled: g.enabled, icon: g.icon, rules: nextRules}
            }, "Правило удалено из группы");
          }, "icon"));
        list.append(row);
      }
      card.append(list);
    }
    return card;
  });

  const finalPol = finalPolicyFromRules();
  const activeSrv = activeProfileObj();
  const defaultSel = select(
    {
      PROXY: `Всё через VPN (${activeSrv ? activeSrv.name : "основной"})`,
      DIRECT: "Напрямую (только выбранные группы через VPN)"
    },
    finalPol,
    value => run({action: "routing-default", value}, "Правило по умолчанию обновлено")
  );
  const defaultCard = children(element("div", undefined, "rg-card default-route"),
    children(element("div", undefined, "rg-head"),
      children(element("div", undefined, "rg-title"),
        groupIconSvg("globe"),
        element("span", "Весь остальной трафик")),
      defaultSel));

  const groupsScroll = children(element("div", undefined, "rg-groups-scroll"),
    ...(groupNodes.length ? groupNodes : [element("p", "Групп пока нет. Нажмите «+», чтобы настроить исключения.", "muted")]),
    defaultCard);
  const presetBar = children(element("div", undefined, "actions"),
    button("+ RU", () => run({action: "apply-rule-preset", value: "ru"}, res => res.reloaded ? "Пресет RU применён" : "Пресет RU добавлен")),
    button("+ AI", () => run({action: "apply-rule-preset", value: "ai"}, res => res.reloaded ? "Пресет AI применён" : "Пресет AI добавлен")),
    button("+ Реклама", () => run({action: "apply-rule-preset", value: "ads"}, res => res.reloaded ? "Пресет «Реклама» применён" : "Пресет «Реклама» добавлен"))
  );
  const groupsPanel = children(element("section", undefined, "panel routing-groups-panel"),
    children(element("div", undefined, "rg-head"),
      element("h2", "Группы правил (" + groups.length + ")"),
      presetBar),
    groupsScroll);

  return [children(element("div", undefined, "routing-fixed-layout"), diagram, groupsPanel)];
}
