"use strict";

function attemptsFromLogs(logs) {
  const routes = new Map(Object.entries(current.routeLabels || model.routeLabels || {}));
  routes.set("direct", "Напрямую");
  const history = new Map();
  for (const log of logs) {
    const connection = log.match(/\[(\d+) [^\]]+\]/);
    if (!connection) continue;
    const id = connection[1];
    const destination = log.match(/inbound(?: packet)? connection to (\S+)/);
    if (destination) {
      const endpoint = destination[1];
      const host = endpoint.match(/^([^:[\]]+):\d+$/)?.[1];
      history.set(id, {endpoint, host: host && !/^\d+(?:\.\d+){3}$/.test(host) ? host : "", result:"Попытка"});
    }
    const attempt = history.get(id);
    if (!attempt) continue;
    const matched = log.match(/router: match\[\d+\] (.+) => route\(([^)]+)\)/);
    if (matched) {
      attempt.rule = matched[1];
      attempt.outbound = routes.get(matched[2]) || matched[2];
      attempt.result = "Маршрут выбран";
    }
    const route = log.match(/outbound\/[^\[]+\[([^\]]+)\]: outbound/);
    if (route && !attempt.rule) {
      attempt.outbound = routes.get(route[1]) || route[1];
      attempt.result = "Маршрут выбран";
    }
    if (/connection (?:upload|download) finished/i.test(log)) attempt.result = "Завершено";
    if (/reject|blocked/i.test(log.slice(log.indexOf(connection[0]) + connection[0].length).split(": inbound")[0])) {
      attempt.result = "Заблокировано";
    } else if (/\bERROR\b/.test(log)) {
      attempt.result = "Ошибка";
    }
  }
  return [...history.values()].reverse();
}

function domainMatchesRule(host, rule) {
  const h = (host || "").toLowerCase();
  const v = (rule.value || "").toLowerCase().replace(/^\.+|\.+$/g, "");
  if (!h || !v) return false;
  if (rule.kind === "DOMAIN") return h === v;
  if (rule.kind === "DOMAIN-SUFFIX") return h === v || h.endsWith("." + v);
  if (rule.kind === "DOMAIN-KEYWORD") return h.includes(v);
  return false;
}

function findDomainMatch(host) {
  for (const g of model.ruleGroups || []) {
    for (const r of g.rules || []) {
      if (domainMatchesRule(host, r)) {
        return {label: `${g.name} (${g.policy})`, enabled: g.enabled};
      }
    }
  }
  for (const r of model.ungroupedRules || []) {
    if (domainMatchesRule(host, r)) {
      return {label: `Правило (${r.policy})`, enabled: true};
    }
  }
  return null;
}

function trafficBody() {
  const wrapper = element("div");
  const needle = trafficFilter.toLowerCase();
  const logs = current.logs || [];
  if (trafficTab === "recorded") {
    const sourceList = (recPaused && recFrozenList) ? recFrozenList : (current.recordedDomains || []);
    const allGroups = sourceList.filter(g =>
      !needle || g.base.includes(needle) || (g.hosts || []).some(h => h.host.includes(needle)));
    const groups = hideExistingRec ? allGroups.filter(g => !findDomainMatch(g.base)) : allGroups;
    const isRecording = Boolean(current.recording);
    const pauseBtn = button(!isRecording ? "Старт" : (recPaused ? "Продолжить" : "Пауза"), async () => {
      if (!isRecording) {
        recPaused = false;
        recFrozenList = null;
        await run({action: "start-domain-record"}, "Запись доменов запущена");
        return;
      }
      if (recPaused) {
        recPaused = false;
        recFrozenList = null;
      } else {
        recPaused = true;
        recFrozenList = current.recordedDomains || [];
      }
      $("traffic-body").replaceChildren(trafficBody());
    });
    pauseBtn.disabled = !current.running;
    const recordBtn = button("", async () => {
      selectedRecRules.clear();
      recPaused = false;
      recFrozenList = null;
      await run({action: "start-domain-record"}, "Запись очищена — откройте нужный сайт, и домены появятся ниже");
    }, "icon");
    recordBtn.title = "Очистить и начать заново";
    recordBtn.setAttribute("aria-label", "Очистить и начать заново");
    recordBtn.append(trashSvgIcon());
    recordBtn.disabled = !current.running;
    const addBtn = button(`Добавить выбранные (${selectedRecRules.size}) в группу`, addSelectedFromLogsDialog, "primary");
    addBtn.disabled = selectedRecRules.size === 0;
    const hideCb = element("input");
    hideCb.type = "checkbox";
    hideCb.checked = hideExistingRec;
    hideCb.addEventListener("change", () => {
      hideExistingRec = hideCb.checked;
      $("traffic-body").replaceChildren(trafficBody());
    });
    const hideLabel = children(element("label", undefined, "rec-toggle"), hideCb, element("span", "Скрыть добавленные"));
    const bar = children(element("div", undefined, "rec-bar"),
      pauseBtn,
      addBtn,
      hideLabel,
      recordBtn);
    wrapper.append(bar);
    if (!groups.length) {
      wrapper.append(element("p", hideExistingRec && allGroups.length
        ? "Все записанные домены уже добавлены в правила."
        : "Пока нет записанных доменов. Откройте нужный сайт (например, банк) — домены появятся здесь.", "muted"));
      return wrapper;
    }
    for (const g of groups) {
      const suffixKey = "DOMAIN-SUFFIX|" + g.base;
      const baseMatch = findDomainMatch(g.base);
      const box = element("div", undefined, "rec-group" + (baseMatch ? " covered" : ""));
      const cb = element("input");
      cb.type = "checkbox";
      cb.checked = selectedRecRules.has(suffixKey);
      cb.title = `Выбрать весь домен *.${g.base} (DOMAIN-SUFFIX)`;
      cb.addEventListener("change", () => {
        if (!recPaused) {
          recPaused = true;
          recFrozenList = current.recordedDomains || [];
        }
        if (cb.checked) selectedRecRules.set(suffixKey, {kind: "DOMAIN-SUFFIX", value: g.base});
        else selectedRecRules.delete(suffixKey);
        $("traffic-body").replaceChildren(trafficBody());
      });
      const isOpen = expandedRecBases.has(g.base);
      const toggleSubs = button(`${isOpen ? "▾" : "▸"} ${pluralRu((g.hosts || []).length, "адрес", "адреса", "адресов")}`, () => {
        if (!recPaused) {
          recPaused = true;
          recFrozenList = current.recordedDomains || [];
        }
        if (isOpen) expandedRecBases.delete(g.base);
        else expandedRecBases.add(g.base);
        $("traffic-body").replaceChildren(trafficBody());
      });
      const checkLabel = children(element("label", undefined, "rec-check-label"),
        cb,
        element("span", `*.${g.base}`, "rec-base"));
      const head = children(element("div", undefined, "rec-head"), checkLabel);
      if (baseMatch) {
        head.append(element("span", baseMatch.label, "rec-badge" + (baseMatch.enabled ? "" : " off")));
      }
      head.append(element("span", `${g.lastRoute || "—"} · ${g.totalHits} зап.`, "rec-meta"), toggleSubs);
      box.append(head);
      if (isOpen) {
        const subs = element("div", undefined, "rec-subs");
        for (const h of g.hosts || []) {
          const exactKey = "DOMAIN|" + h.host;
          const hostMatch = findDomainMatch(h.host);
          const scb = element("input");
          scb.type = "checkbox";
          scb.checked = selectedRecRules.has(exactKey);
          scb.addEventListener("change", () => {
            if (!recPaused) {
              recPaused = true;
              recFrozenList = current.recordedDomains || [];
            }
            if (scb.checked) selectedRecRules.set(exactKey, {kind: "DOMAIN", value: h.host});
            else selectedRecRules.delete(exactKey);
            $("traffic-body").replaceChildren(trafficBody());
          });
          const subRow = children(element("label", undefined, "rec-sub"),
            scb,
            element("span", h.host));
          if (hostMatch) {
            subRow.append(element("span", hostMatch.label, "rec-badge" + (hostMatch.enabled ? "" : " off")));
          }
          subRow.append(element("span", `(${h.lastRoute || "—"} · ${h.hits})`));
          subs.append(subRow);
        }
        box.append(subs);
      }
      wrapper.append(box);
    }
    return wrapper;
  }
  if (trafficTab === "dns" || trafficTab === "core") {
    const filtered = logs.filter(line => (trafficTab === "core" || /\bdns\b/i.test(line)) &&
      line.toLowerCase().includes(needle));
    return children(wrapper,element("pre",filtered.join("\n") || "Нет записей"));
  }
  if (trafficTab === "history") {
    const attempts = attemptsFromLogs(logs).filter(attempt =>
      [attempt.host, attempt.endpoint, attempt.rule, attempt.outbound, attempt.result].join(" ").toLowerCase().includes(needle));
    return children(wrapper, children(element("div", undefined, "table-wrap"),
      table(["Домен или IP", "Правило", "Маршрут", "Состояние", ""], attempts.map(attempt => [
        attempt.host || attempt.endpoint,
        attempt.rule || "—",
        attempt.outbound || "—",
        attempt.result,
        attempt.host ? button("Создать правило", () => quickRule(attempt.host)) : ""
      ]))));
  }
  const session = current.connections || {};
  const labels = new Map(Object.entries(current.routeLabels || model.routeLabels || {}));
  const records = (session.connections || []).map(connection => {
    const meta = connection.metadata || {};
    const host = meta.host || meta.destinationIP || "—";
    const rule = [connection.rule,connection.rulePayload].filter(Boolean).join(" ");
    const chain = (connection.chains || []).map(tag => labels.get(tag) || tag).join(" → ");
    return {host,meta,rule,chain,connection};
  }).filter(row => [row.host,row.rule,row.chain].join(" ").toLowerCase().includes(needle));
  const stats = children(element("div",undefined,"stats"),element("small","Активные · "+records.length),
    element("small","↓ "+bytes(session.downloadTotal)),element("small","↑ "+bytes(session.uploadTotal)));
  const rows = records.map(({host,meta,rule,chain,connection}) => [
    host,meta.network || "—",rule || "—",chain || "—",bytes(connection.download),
    meta.host ? button("Создать правило",() => quickRule(meta.host)) : ""
  ]);
  return children(wrapper,stats,children(element("div",undefined,"table-wrap"),
    table(["Домен или IP","Сеть","Правило","Маршрут","Загружено",""],rows)));
}

function traffic() {
  const tabs = {recorded:"Запись доменов",active:"Активные",history:"Попытки",dns:"DNS",core:"Журнал ядра"};
  const kind = select(tabs,trafficTab,async value => {
    trafficTab = value;
    await pollRuntime();
    if ($("traffic-body")) $("traffic-body").replaceChildren(trafficBody());
  });
  const filter = input("search", "Поиск", trafficFilter);
  filter.setAttribute("aria-label", "Поиск");
  filter.oninput = () => {
    trafficFilter = filter.value;
    $("traffic-body").replaceChildren(trafficBody());
  };
  const host = children(element("div"),trafficBody());
  host.id = "traffic-body";
  const exportLog = button("Экспорт журнала",async () => {
    let lines = current.logs || [];
    if (!lines.length && current.running) {
      try {
        const snap = await api("/api/runtime?view=traffic&tab=core");
        lines = snap.logs || [];
      } catch {}
    }
    const dns = trafficTab === "dns";
    const entries = dns ? lines.filter(line => /\bdns\b/i.test(line)) : lines;
    if (!entries.length) {
      notify("В журнале пока нет записей",true);
      return;
    }
    download({name:dns ? "rift-dns.txt" : "rift-connections.txt",text:entries.join("\n")});
  });
  return [panel(undefined,children(element("div",undefined,"toolbar"),kind,filter,exportLog),host)];
}
