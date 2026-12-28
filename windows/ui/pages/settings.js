"use strict";

function settings() {
  const s = model.settings || {};
  const capture = select(captureLabels, s.capture, value => run({action: "listen", value}));
  capture.disabled = Boolean(current.running);
  const savePerf = patch => run({
    action: "perf-settings",
    perf: {
      debugLog: Boolean(s.debugLog),
      dnsStrategy: s.dnsStrategy || "ipv4_only",
      secureDns: s.secureDns || "auto",
      utlsFingerprint: s.utlsFingerprint || "chrome",
      tlsFragment: Boolean(s.tlsFragment),
      strictRoute: Boolean(s.strictRoute),
      tunStack: s.tunStack || "mixed",
      tunMtu: Number(s.tunMtu) || 1400,
      ...patch
    }
  }, current.running ? "Сохранено. Переподключите Rift для применения." : "Настройки производительности сохранены");
  const secureDns = select(
    {
      auto: "Авто (DoH · Google + CF)",
      "cloudflare-doh": "Cloudflare DoH (1.1.1.1)",
      "google-doh": "Google DoH (8.8.8.8)",
      "quad9-doh": "Quad9 DoH (9.9.9.9)",
      "adguard-doh": "AdGuard DoH (94.140.14.14)",
      "cloudflare-dot": "Cloudflare DoT (1.1.1.1:853)",
      "google-dot": "Google DoT (8.8.8.8:853)",
      udp: "Обычный UDP (8.8.8.8)"
    },
    s.secureDns || "auto",
    value => savePerf({secureDns: value})
  );
  const dnsStrategy = select(
    {prefer_ipv4: "Сначала IPv4 (быстрее на Windows)", ipv4_only: "Только IPv4", prefer_ipv6: "Сначала IPv6"},
    s.dnsStrategy || "ipv4_only",
    value => savePerf({dnsStrategy: value})
  );
  const utlsFp = select(
    {chrome: "Chrome (по умолчанию)", firefox: "Firefox", safari: "Safari", off: "Выключен (off)"},
    s.utlsFingerprint || "chrome",
    value => savePerf({utlsFingerprint: value})
  );
  const tlsFragment = element("input");
  tlsFragment.type = "checkbox";
  tlsFragment.checked = Boolean(s.tlsFragment);
  tlsFragment.addEventListener("change", () => savePerf({tlsFragment: tlsFragment.checked}));
  const strictRoute = element("input");
  strictRoute.type = "checkbox";
  strictRoute.checked = Boolean(s.strictRoute);
  strictRoute.addEventListener("change", () => savePerf({strictRoute: strictRoute.checked}));
  const debugLog = element("input");
  debugLog.type = "checkbox";
  debugLog.checked = Boolean(s.debugLog);
  debugLog.addEventListener("change", () => savePerf({debugLog: debugLog.checked}));
  const tunStack = select({mixed: "Mixed (рекомендуется)", system: "System (быстрее для TCP)", gvisor: "gVisor"},
    s.tunStack || "mixed", value => savePerf({tunStack: value}));
  const tunMtu = select({"1280": "1280 (мобильный интернет)", "1400": "1400 (рекомендуется)", "1500": "1500", "9000": "9000"},
    String(s.tunMtu || 1400), value => savePerf({tunMtu: Number(value)}));
  const autoStart = element("input");
  autoStart.type = "checkbox";
  autoStart.checked = Boolean(s.autoStart);
  autoStart.addEventListener("change", () => run(
    {action: "autostart", enabled: autoStart.checked},
    autoStart.checked ? "Автозапуск с Windows включён" : "Автозапуск с Windows отключён",
    true
  ));
  const subInterval = select({
    "0": "Выключено",
    "1": "Каждый 1 час",
    "3": "Каждые 3 часа",
    "6": "Каждые 6 часов",
    "12": "Каждые 12 часов",
    "24": "Каждые 24 часа"
  }, String(s.subUpdateHours || 0), value => run(
    {action: "sub-update-hours", hours: Number(value)},
    value === "0" ? "Автообновление подписок выключено" : `Автообновление подписок: каждые ${value} ч.`,
    true
  ));

  const currentSpeedUnit = getSpeedUnit();
  const speedSeg = element("div", undefined, "segmented-control");
  speedSeg.setAttribute("role", "group");
  speedSeg.setAttribute("aria-label", "Единицы измерения скорости");
  for (const [val, label, hint] of [
    ["bytes", "Байты", "КБ/с · МБ/с"],
    ["bits", "Биты", "Кбит/с · Мбит/с"]
  ]) {
    const segBtn = button(label, () => {
      if (getSpeedUnit() === val) return;
      setSpeedUnit(val, true);
      notify(`Единицы скорости: ${label.toLowerCase()} (${hint})`, false, true);
      render();
    }, "seg-btn" + (currentSpeedUnit === val ? " active" : ""));
    segBtn.setAttribute("aria-pressed", String(currentSpeedUnit === val));
    segBtn.title = hint;
    speedSeg.append(segBtn);
  }

  const currentVer = $("app-version-pill")?.dataset.version || availableUpdate?.currentVersion || "1.1.4";
  const updateStatusText = availableUpdate?.available
    ? `Доступна новая версия v${availableUpdate.latestVersion}`
    : `Текущая версия v${currentVer}`;

  const textAnimToggle = element("input");
  textAnimToggle.type = "checkbox";
  textAnimToggle.checked = !s.textAnimationOff;
  textAnimToggle.addEventListener("change", () => {
    try { localStorage.setItem("rp-text-anim", textAnimToggle.checked ? "on" : "off"); } catch {}
    run({action: "text-anim", enabled: textAnimToggle.checked}, textAnimToggle.checked ? "Анимация текста включена" : "Анимация текста отключена", true);
  });

  const appCard = panel("Приложение и внешний вид",
    setting("Единицы измерения скорости", speedSeg),
    setting("Анимация текста", textAnimToggle),
    setting("Запускать Rift вместе с Windows", autoStart),
    setting("Автообновление подписок", subInterval)
  );
  appCard.classList.add("settings-card");

  const settingWithInfo = (label, control, infoText) => {
    const row = setting(label, control);
    if (!infoText) return row;
    const labelEl = row.firstElementChild;
    const wrap = element("div", undefined, "setting-wrap");
    const infoBox = element("div", infoText, "setting-info-box");
    infoBox.hidden = true;
    const infoBtn = element("button", "i", "setting-info-btn");
    infoBtn.type = "button";
    infoBtn.setAttribute("aria-label", `Подробнее: ${label}`);
    infoBtn.setAttribute("aria-expanded", "false");
    infoBtn.title = infoText;
    infoBtn.addEventListener("click", e => {
      e.stopPropagation();
      const open = infoBox.hidden;
      infoBox.hidden = !open;
      infoBtn.setAttribute("aria-expanded", String(open));
      infoBtn.classList.toggle("active", open);
    });
    if (labelEl) {
      const labelGroup = children(element("div", undefined, "setting-label-group"), labelEl, infoBtn);
      row.prepend(labelGroup);
    }
    wrap.append(row, infoBox);
    return wrap;
  };

  const fallbackOptions = {"": "Выключен"};
  for (const p of (s.profiles || [])) {
    if (p.id !== s.activeProfile) fallbackOptions[p.id] = p.name;
  }
  const fallbackSelect = select(
    fallbackOptions,
    fallbackOptions[s.fallbackProfile] ? s.fallbackProfile : "",
    value => run(
      {action: "fallback-profile", id: value},
      value ? "Запасной сервер выбран" : "Запасной сервер отключён",
      true
    )
  );

  const netCard = panel("Сеть и производительность",
    settingWithInfo("Режим подключения", capture, "Системный прокси перенаправляет браузеры и программы без прав администратора. TUN перехватывает весь трафик системы (включая игры и UDP), требуются права администратора. Локальный режим просто открывает прокси на 127.0.0.1."),
    settingWithInfo("Запасной сервер", fallbackSelect, "Если основной сервер перестанет отвечать, Rift автоматически переключит трафик на запасной сервер без обрыва работы."),
    settingWithInfo("Защищённый DNS (DoH / DoT)", secureDns, "Шифрует DNS-запросы через HTTPS или TLS, чтобы провайдер не видел, какие сайты вы открываете, и не мог подменить ответы."),
    settingWithInfo("Стратегия DNS", dnsStrategy, "Определяет, использовать ли IPv4 и IPv6. Рекомендуется «Только IPv4» для максимальной стабильности и защиты от утечек IPv6."),
    settingWithInfo("TLS-отпечаток (uTLS)", utlsFp, "Маскирует TLS-рукопожатие VPN под обычный браузер (Chrome, Firefox или Safari), снижая риск обнаружения системами DPI."),
    settingWithInfo("TLS Fragment", tlsFragment, "Разбивает первый TLS-пакет (ClientHello) на мелкие фрагменты, чтобы обойти фильтры DPI по SNI. Включайте, если сервер блокируется при подключении."),
    settingWithInfo("Строгая маршрутизация TUN", strictRoute, "Блокирует утечки трафика в обход VPN-туннеля в режиме TUN, при этом сохраняя доступ к локальной сети и роутеру."),
    settingWithInfo("Стек TUN", tunStack, "Сетевой стек виртуального адаптера. «Mixed» — оптимальный баланс скорости и совместимости; «gVisor» — безопасный fallback при проблемах с системным стеком."),
    settingWithInfo("MTU для TUN", tunMtu, "Максимальный размер сетевого пакета. 1400 подходит для большинства сетей; при проблемах на мобильном интернете можно снизить до 1280."),
    settingWithInfo("Подробный debug-журнал ядра", debugLog, "Записывает детальную отладку sing-box. Включайте только для диагностики — в обычной работе немного снижает скорость."),
    element("p", "TUN запускается с правами администратора. Локальный режим открывает прокси на 127.0.0.1.", "setting-note")
  );
  netCard.classList.add("settings-card");

  const updateRow = children(element("div", undefined, "setting"),
    children(element("div", undefined, "update-meta"),
      element("span", updateStatusText, availableUpdate?.available ? "update-available-text" : "muted")
    ),
    button(availableUpdate?.available ? `Обновить до v${availableUpdate.latestVersion}` : "Проверить обновления", async () => {
      try {
        const hadAvailable = !!availableUpdate?.available;
        const info = await api("/api/action", {action: "check-update"}, 12000);
        availableUpdate = info;
        if (info.available) {
          if (hadAvailable) {
            await openUpdateProgressModal(info.latestVersion);
            return;
          }
          notify(`Найдена новая версия v${info.latestVersion}. Нажмите «Обновить» для установки`, false, true);
          render();
        } else {
          notify(`Установлена последняя версия v${info.currentVersion}`, false, true);
          if (hadAvailable) render();
        }
      } catch (err) {
        notify(err.message, true);
      }
    }, availableUpdate?.available ? "primary" : undefined)
  );

  const backupImportBtn = button("Импорт бэкапа", async () => {
    const hasExisting = (s.profiles || []).length > 0 || (s.subscriptions || []).length > 0;
    if (hasExisting && !window.confirm("Импорт бэкапа заменит текущие серверы, подписки и правила маршрутизации. Продолжить?")) {
      return;
    }
    try {
      const res = await api("/api/action", {action: "import-backup-file"});
      if (res?.cancelled) return;
      if (!res?.fallback) {
        await updateState();
        await pollRuntime();
        notify(`Импортировано: серверов ${res.profiles ?? 0}, подписок ${res.subscriptions ?? 0}, групп правил ${res.groups ?? 0}`, false, true);
        return;
      }
    } catch (err) {
      notify(err.message || "Ошибка импорта бэкапа", true, true);
      return;
    }
    const picker = input("file", "");
    picker.accept = ".json,application/json";
    picker.onchange = async () => {
      const file = picker.files?.[0];
      if (!file) return;
      try {
        const text = await file.text();
        const res = await act({action: "import-backup", text}, null);
        notify(`Импортировано: серверов ${res.profiles ?? 0}, подписок ${res.subscriptions ?? 0}, групп правил ${res.groups ?? 0}`, false, true);
      } catch (err) {
        notify(err.message || "Ошибка импорта бэкапа", true, true);
      }
    };
    picker.click();
  }, "primary");

  const backupExportBtn = button("Экспорт бэкапа", async () => {
    try {
      const res = await api("/api/action", {action: "export-backup"});
      if (res?.cancelled) return;
      if (res?.saved) {
        notify(`Резервная копия сохранена: ${res.path}`, false, true);
        return;
      }
      if (res?.fallback && typeof res.text === "string") {
        await download({name: res.name || "rift-backup.json", text: res.text});
        return;
      }
      const resp = await (window.__rpFetch || window.fetch)("/api/backup");
      if (!resp.ok) throw new Error("Не удалось выгрузить бэкап");
      const text = await resp.text();
      await download({name: "rift-backup.json", text});
    } catch (err) {
      notify(err.message || "Ошибка экспорта бэкапа", true, true);
    }
  });

  const updateBanner = children(element("section", undefined, "panel settings-card update-top-card"),
    updateRow
  );

  const systemCard = panel("Система и резервная копия",
    setting("Резервная копия", children(element("div", undefined, "actions"), backupImportBtn, backupExportBtn)),
    children(element("div", undefined, "actions"),
      button("Ярлык на рабочем столе", async () => {
        try {
          await api("/api/action", {action: "create-shortcut"});
          notify("Ярлык Rift создан на рабочем столе", false, true);
        } catch (err) {
          notify(err.message, true);
        }
      }),
      button("Завершить Rift", async () => {
        await api("/api/action", {action: "quit"});
        setTimeout(() => window.close(), 150);
      }, "danger")
    )
  );
  systemCard.classList.add("settings-card");

  const tabsBar = element("div", undefined, "settings-tabs");
  tabsBar.setAttribute("role", "tablist");
  tabsBar.setAttribute("aria-label", "Категории настроек");
  for (const [id, title] of [
    ["all", "Все"],
    ["app", "Приложение"],
    ["network", "Сеть и TUN"],
    ["system", "Система"]
  ]) {
    const tabBtn = button(title, () => {
      if (settingsTab === id) return;
      settingsTab = id;
      render();
    }, "settings-tab" + (settingsTab === id ? " active" : ""));
    tabBtn.setAttribute("role", "tab");
    tabBtn.setAttribute("aria-selected", String(settingsTab === id));
    tabsBar.append(tabBtn);
  }

  const grid = element("div", undefined, "settings-grid" + (settingsTab === "all" ? "" : " single"));
  if (settingsTab === "all") {
    const leftCol = children(element("div", undefined, "settings-col"), appCard, systemCard);
    const rightCol = children(element("div", undefined, "settings-col"), netCard);
    grid.append(leftCol, rightCol);
  } else if (settingsTab === "app") {
    grid.append(appCard);
  } else if (settingsTab === "network") {
    grid.append(netCard);
  } else {
    grid.append(systemCard);
  }

  return [children(element("div", undefined, "settings-shell"), updateBanner, tabsBar, grid)];
}

async function openUpdateProgressModal(version) {
  const dlg = element("dialog", undefined, "update-progress-dialog");
  const title = element("h3", "Обновление Rift", "upd-title");
  const verPill = element("span", `v${version}`, "upd-ver-pill");
  const head = children(element("div", undefined, "upd-head"), title, verPill);

  const dot = element("span", undefined, "upd-dot");
  const stageEl = element("span", "Отключение VPN", "upd-stage-text");
  const stageRow = children(element("div", undefined, "upd-stage-row"), dot, stageEl);

  const fill = element("div", undefined, "upd-bar-fill");
  const track = children(element("div", undefined, "upd-bar-track"), fill);

  const bytesEl = element("span", "Подготовка", "upd-meta-bytes");
  const pctEl = element("span", "0%", "upd-meta-pct");
  const metaEl = children(element("div", undefined, "upd-meta"), bytesEl, pctEl);

  const errEl = element("div", "", "upd-error");
  errEl.hidden = true;

  const closeBtn = button("Закрыть", () => {
    dlg.close();
    dlg.remove();
  });
  const actions = children(element("div", undefined, "upd-actions"), closeBtn);
  actions.hidden = true;

  const card = children(element("div", undefined, "upd-card"), head, stageRow, track, metaEl, errEl, actions);
  dlg.append(card);
  dlg.addEventListener("cancel", e => {
    if (actions.hidden) e.preventDefault();
  });
  document.body.append(dlg);
  dlg.showModal();

  const fmtMB = n => (n / (1024 * 1024)).toFixed(1).replace(".", ",");
  const stageLabels = {
    disconnecting: "Отключение VPN",
    downloading: "Загрузка обновления",
    verifying: "Проверка SHA-256",
    installing: "Установка и перезапуск"
  };

  let timer = null;
  const showError = msg => {
    if (timer) clearInterval(timer);
    dot.classList.add("error");
    stageEl.textContent = "Ошибка обновления";
    errEl.textContent = msg || "Не удалось установить обновление";
    errEl.hidden = false;
    actions.hidden = false;
  };

  try {
    await api("/api/action", {action: "apply-update"}, 15000);
  } catch (err) {
    showError(err?.message || "Не удалось запустить обновление");
    return;
  }

  timer = setInterval(async () => {
    try {
      const p = await api("/api/update-progress", null, 5000);
      if (!p) return;
      if (p.stage === "error") {
        showError(p.error);
        return;
      }
      if (stageLabels[p.stage]) stageEl.textContent = stageLabels[p.stage];
      const pct = Math.max(0, Math.min(100, Number(p.percent) || 0));
      fill.style.width = `${pct}%`;
      pctEl.textContent = `${pct}%`;
      if (p.total > 0) {
        bytesEl.textContent = `${fmtMB(p.downloaded)} / ${fmtMB(p.total)} МБ`;
      } else if (p.downloaded > 0) {
        bytesEl.textContent = `${fmtMB(p.downloaded)} МБ`;
      }
      if (p.stage === "installing") {
        dot.classList.add("ok");
        clearInterval(timer);
      }
    } catch (_) {
      clearInterval(timer);
    }
  }, 250);
}
