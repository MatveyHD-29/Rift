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
  const dlg = element("dialog", undefined, "rg-editor-dialog");
  const nameInput = input("text", "Например: Банки", existing ? existing.name : "");
  const policySel = select(policyOptions(), existing ? existing.policy : "DIRECT");
  const iconSel = iconPicker(existing ? resolveGroupIconKey(existing) : "globe");

  let rules = (existing && existing.rules) ? existing.rules.map(r => ({...r})) : [];
  let searchQuery = "";

  const searchInput = input("text", "Поиск по доменам и правилам…");
  const quickAddInput = input("text", "Добавить домен (напр. vk.com) или DOMAIN,site.com");
  const countEl = element("span", "", "rg-editor-count");
  const listEl = element("div", undefined, "rg-editor-list");
  const errEl = element("div", "", "upd-error");
  errEl.hidden = true;

  const shortKind = k => ({
    "DOMAIN-SUFFIX": "SUFFIX",
    "DOMAIN-KEYWORD": "KEYWORD",
    "DOMAIN-REGEX": "REGEX",
    "PROCESS-NAME": "APP",
    "RULE-SET": "SET"
  }[k] || k);

  function parseRuleLine(raw) {
    const line = raw.trim();
    if (!line) return null;
    const parts = line.split(",").map(s => s.trim()).filter(Boolean);
    if (parts.length === 1) return {kind: "DOMAIN-SUFFIX", value: parts[0]};
    return {kind: parts[0].toUpperCase(), value: parts[1], extra: parts.slice(2).join(",")};
  }

  function addQuickRule() {
    const lines = quickAddInput.value.split(/[\r\n]+/).map(parseRuleLine).filter(Boolean);
    if (!lines.length) return;
    for (const entry of lines) {
      const dup = rules.some(r => r.kind === entry.kind && r.value.toLowerCase() === entry.value.toLowerCase());
      if (!dup) rules.unshift(entry);
    }
    quickAddInput.value = "";
    renderList();
  }

  quickAddInput.addEventListener("keydown", e => {
    if (e.key === "Enter") {
      e.preventDefault();
      addQuickRule();
    }
  });
  searchInput.addEventListener("input", () => {
    searchQuery = searchInput.value.trim().toLowerCase();
    renderList();
  });

  function renderList() {
    const filtered = searchQuery
      ? rules.filter(r => `${r.kind} ${r.value} ${r.extra || ""}`.toLowerCase().includes(searchQuery))
      : rules;
    countEl.textContent = searchQuery
      ? `Показано ${filtered.length} из ${rules.length}`
      : pluralRu(rules.length, "правило", "правила", "правил");
    listEl.replaceChildren();
    if (!filtered.length) {
      listEl.append(element("div", searchQuery ? "Ничего не найдено" : "В группе пока нет правил — добавьте домен выше", "rg-editor-empty"));
      return;
    }
    for (const r of filtered) {
      const row = children(element("div", undefined, "rg-editor-row"),
        element("span", r.extra ? `${r.value} · ${r.extra}` : r.value, "rg-editor-val"),
        element("span", shortKind(r.kind), "rg-editor-kind"),
        button("×", () => {
          rules = rules.filter(item => item !== r);
          renderList();
        }, "icon rg-editor-del"));
      listEl.append(row);
    }
  }

  const closeBtn = button("×", () => { dlg.close(); dlg.remove(); }, "icon");
  const head = children(element("div", undefined, "rg-editor-head"),
    element("h3", existing ? `Группа «${existing.name}»` : "Новая группа правил"),
    closeBtn);

  const metaRow = children(element("div", undefined, "rg-editor-meta"),
    children(element("label", undefined, "dialog-field"), element("span", "Название"), nameInput),
    children(element("label", undefined, "dialog-field"), element("span", "Маршрут"), policySel));

  const iconRow = children(element("div", undefined, "rg-editor-icon-row"),
    element("span", "Иконка", "muted"),
    iconSel);

  const quickBar = children(element("div", undefined, "rg-editor-toolbar"),
    quickAddInput,
    button("+ Добавить", addQuickRule));

  const searchBar = children(element("div", undefined, "rg-editor-search-row"),
    searchInput,
    countEl);

  const saveBtn = button("Сохранить", async () => {
    const trimmedName = nameInput.value.trim();
    if (!trimmedName) {
      errEl.textContent = "Укажите название группы";
      errEl.hidden = false;
      return;
    }
    saveBtn.disabled = true;
    errEl.hidden = true;
    try {
      await act({
        action: "save-rule-group",
        ruleGroup: {
          original: existing ? existing.name : "",
          name: trimmedName,
          policy: policySel.value,
          enabled: existing ? existing.enabled : true,
          icon: iconSel.value,
          rules
        }
      }, res => res.reloaded ? "Группа сохранена и применена" : "Группа сохранена");
      dlg.close();
      dlg.remove();
    } catch (err) {
      errEl.textContent = err?.message || "Ошибка сохранения";
      errEl.hidden = false;
      saveBtn.disabled = false;
    }
  }, "primary");

  const foot = children(element("div", undefined, "rg-editor-foot"),
    button("Отмена", () => { dlg.close(); dlg.remove(); }),
    saveBtn);

  dlg.append(children(element("div", undefined, "rg-editor-shell"),
    head, metaRow, iconRow, quickBar, searchBar, listEl, errEl, foot));
  dlg.addEventListener("close", () => dlg.remove());
  document.body.append(dlg);
  renderList();
  dlg.showModal();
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
    {name: "Остальной трафик", policy: finalPol === "PROXY" ? "PROXY" : finalPol, enabled: true, isDefault: true}
  ];
  const height = Math.max(150, nodes.length * 44 + 24);
  const midY = Math.round(height / 2);
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("class", "routing-svg");
  svg.setAttribute("viewBox", `0 0 720 ${height}`);
  const running = Boolean(current.running);
  const dark = document.documentElement.dataset.theme === "dark";
  const boxFill = dark ? "#141415" : "#fafafa";
  const boxStroke = dark ? "rgba(237, 237, 237, 0.10)" : "rgba(23, 23, 23, 0.10)";
  const txtMain = dark ? "#ededed" : "#171717";
  const txtSub = dark ? "#85858b" : "#737373";
  const coreFill = dark ? "#232325" : "#171717";
  const coreStroke = dark ? "rgba(237, 237, 237, 0.16)" : "rgba(23, 23, 23, 0.16)";
  const coreTxt = dark ? "#ededed" : "#fafafa";
  const coreSubTxt = dark ? "#85858b" : "#a1a1a6";
  const accent = dark ? "#3b82f6" : "#2563eb";
  const directColor = dark ? "#85858b" : "#737373";
  const rejectColor = dark ? "#e5484d" : "#dc2626";

  const mk = (tag, attrs, text) => {
    const el = document.createElementNS(ns, tag);
    for (const [k, v] of Object.entries(attrs || {})) el.setAttribute(k, String(v));
    if (text !== undefined) el.textContent = text;
    return el;
  };

  // Input arc
  const inPath = mk("path", {
    class: "route-arc " + (running ? "active-blue" : "inactive"),
    d: `M 124 ${midY} C 172 ${midY}, 192 ${midY}, 240 ${midY}`
  });
  svg.append(inPath);

  const pulseSpecs = [{path: inPath, active: running, direct: false, speed: 0.0085, t: 0.0}];

  nodes.forEach((g, idx) => {
    const y = 26 + idx * 44;
    const pol = String(g.policy).toUpperCase();
    const isDirect = pol === "DIRECT";
    const isReject = pol === "REJECT" || pol === "REJECT-DROP";
    const active = running && g.enabled && !isReject;
    const cls = !active ? "inactive" : (isDirect ? "active-direct" : "active-blue");
    const arcPath = mk("path", {
      class: "route-arc " + cls,
      d: `M 352 ${midY} C 425 ${midY}, 440 ${y}, 492 ${y}`
    });
    svg.append(arcPath);
    pulseSpecs.push({path: arcPath, active, direct: isDirect, speed: 0.0055, t: ((idx + 1) * 0.19) % 1});
  });

  // Animated Data Pulses Layer
  const pulseLayer = mk("g", {id: "pulseLayer"});
  svg.append(pulseLayer);

  nodes.forEach((g, idx) => {
    const y = 26 + idx * 44;
    const pol = String(g.policy).toUpperCase();
    const isDirect = pol === "DIRECT";
    const isReject = pol === "REJECT" || pol === "REJECT-DROP";
    const dotFill = isReject ? rejectColor : (isDirect ? directColor : accent);
    const grp = mk("g", {transform: `translate(492, ${y - 16})`, opacity: g.enabled ? "1" : "0.45"});
    grp.append(
      mk("rect", {width: 220, height: 32, rx: 8, fill: boxFill, stroke: g.isDefault ? coreStroke : boxStroke, "stroke-width": 1}),
      mk("circle", {cx: 14, cy: 16, r: 3.5, fill: dotFill}),
      mk("text", {x: 26, y: 20, "font-size": 12.5, "font-weight": 500, fill: txtMain}, g.name.slice(0, 17)),
      mk("text", {x: 208, y: 20, "text-anchor": "end", "font-size": 11, "font-family": "var(--font-mono)", fill: txtSub}, String(g.policy).slice(0, 14))
    );
    svg.append(grp);
  });

  // Source box
  const src = mk("g", {transform: `translate(8, ${midY - 24})`});
  src.append(
    mk("rect", {width: 116, height: 48, rx: 10, fill: boxFill, stroke: boxStroke, "stroke-width": 1}),
    mk("text", {x: 58, y: 21, "text-anchor": "middle", "font-size": 12.5, "font-weight": 500, fill: txtMain}, "Устройство"),
    mk("text", {x: 58, y: 37, "text-anchor": "middle", "font-size": 11, fill: txtSub}, "Весь трафик")
  );
  svg.append(src);

  // Core box
  const core = mk("g", {transform: `translate(240, ${midY - 30})`});
  core.append(
    mk("rect", {width: 112, height: 60, rx: 12, fill: coreFill, stroke: coreStroke, "stroke-width": 1}),
    mk("circle", {cx: 56, cy: 20, r: 7, fill: "none", stroke: accent, "stroke-width": 1.5, "stroke-dasharray": "3 2"}),
    mk("circle", {cx: 56, cy: 20, r: 2.5, fill: accent}),
    mk("text", {x: 56, y: 42, "text-anchor": "middle", "font-size": 12.5, "font-weight": 500, fill: coreTxt}, "Rift"),
    mk("text", {x: 56, y: 54, "text-anchor": "middle", "font-size": 10.5, "font-family": "var(--font-mono)", fill: coreSubTxt}, "sing-box")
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
    children(element("span", undefined, "legend-item"), element("span", undefined, "legend-dot blue"), document.createTextNode("Туннель")),
    children(element("span", undefined, "legend-item"), element("span", undefined, "legend-dot gray"), document.createTextNode("Напрямую")),
    children(element("span", undefined, "legend-item"), element("span", undefined, "legend-dot red"), document.createTextNode("Блокировка")));
  return children(element("section", undefined, "diagram-panel"),
    children(element("div", undefined, "diagram-head"), element("span", "Схема разделения трафика", "diagram-label"), legend),
    svg);
}

function routing() {
  const groups = model.ruleGroups || model.settings?.routing?.groups || [];
  const diagram = buildRoutingDiagram(groups);
  const groupNodes = groups.map(g => {
    const card = element("div", undefined, "rg-card" + (g.enabled ? "" : " disabled"));
    const title = children(element("div", undefined, "rg-title"),
      groupIconSvg(resolveGroupIconKey(g)),
      element("span", g.name),
      element("span", pluralRu((g.rules || []).length, "правило", "правила", "правил"), "rg-count"));
    title.title = "Открыть домены и правила группы";
    title.addEventListener("click", () => ruleGroupDialog(g));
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
    const delGroupBtn = children(button("", () => run({action: "delete-rule-group", name: g.name}, "Группа удалена"), "icon rg-del-btn"), srvLineIcon("close"));
    delGroupBtn.title = "Удалить группу";
    const actions = children(element("div", undefined, "actions"),
      polSel,
      button("+ Правило", () => manualRuleDialog(g)),
      button("Изменить", () => ruleGroupDialog(g)),
      delGroupBtn,
      toggle);
    card.append(children(element("div", undefined, "rg-head"), title, actions));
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
    children(element("div", undefined, "rg-panel-head"),
      element("h2", "Группы правил (" + groups.length + ")"),
      presetBar),
    groupsScroll);

  return [children(element("div", undefined, "routing-fixed-layout"), diagram, groupsPanel)];
}
