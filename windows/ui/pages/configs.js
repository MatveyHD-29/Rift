"use strict";

function importFiles() {
  const picker = input("file","");
  picker.multiple = true;
  picker.accept = ".conf,.module,.sgmodule,.js";
  picker.onchange = async () => {
    let count = 0;
    for (const file of picker.files) {
      if (file.size > 7_000_000) {
        notify("Файл слишком большой: "+file.name,true);
        return;
      }
      try {
        await act({action:"document", name:file.name, text:await file.text(), enabled:true});
        count++;
      } catch (error) {
        notify(error.message,true);
        return;
      }
    }
    if (count) notify("Импортировано файлов: "+count);
  };
  picker.click();
}

function newConfig() {
  const name = input("text","local.conf");
  dialog("Новая конфигурация",[["Имя файла",name]],async () => {
    const file = name.value.trim() || "local.conf";
    if ((model.settings.documents || []).some(doc => doc.name === file)) throw new Error("Файл с таким именем уже есть");
    await act({action:"document",name:file,text:"[Rule]\nFINAL,DIRECT\n",enabled:true});
    openDoc(file);
  },"Создать");
}

function importConfigLink() {
  const address = input("url","https://example.com/rules.conf");
  const name = input("text","Использовать имя из ссылки");
  dialog("Импорт по ссылке",[["Ссылка на файл",address],["Имя файла",name]],async () => {
    const result = await act({action:"download-document",value:address.value,name:name.value},"Файл загружен");
    openDoc(result.name);
  },"Импортировать");
}

function duplicateDocument(doc) {
  const suggested = doc.name.replace(/(\.[^.]+)$/," — копия$1");
  const name = input("text","Имя файла",suggested);
  dialog("Дублировать файл",[["Новое имя",name]],async () => {
    await act({action:"duplicate-document",name:doc.name,value:name.value},"Копия сохранена");
    openDoc(name.value.trim());
  },"Создать копию");
}

function openDoc(name) {
  editing = name;
  showSource = false;
  render();
}

async function download(doc) {
  const isJSON = (doc.name || "").toLowerCase().endsWith(".json");
  if (typeof window.showSaveFilePicker === "function") {
    try {
      const handle = await window.showSaveFilePicker({
        suggestedName: doc.name,
        types: isJSON
          ? [{description: "JSON резервная копия", accept: {"application/json": [".json"]}}]
          : [{description: "Конфигурация / Текст", accept: {"text/plain": [".conf", ".txt", ".module", ".sgmodule", ".js"]}}]
      });
      const writable = await handle.createWritable();
      await writable.write(doc.text);
      await writable.close();
      notify(`Файл «${doc.name}» сохранён`, false, true);
      return;
    } catch (err) {
      if (err?.name === "AbortError") return;
    }
  }
  const url = URL.createObjectURL(new Blob([doc.text],{type: isJSON ? "application/json;charset=utf-8" : "text/plain;charset=utf-8"}));
  const link = element("a");
  link.href = url;
  link.download = doc.name;
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url),2000);
}

function summarizeConf(text) {
  let section = "";
  let rules = 0, groups = 0, hosts = 0;
  let dns = "Системный";
  let finalPol = "PROXY";
  for (const raw of (text || "").split("\n")) {
    const line = raw.trim();
    if (!line) continue;
    if (/^\[.*\]$/.test(line)) {
      section = line.slice(1, -1).trim().toLowerCase();
      continue;
    }
    if (section === "rule") {
      if (line.startsWith("# @group ")) groups++;
      else if (!line.startsWith("#") && !line.startsWith(";")) {
        rules++;
        const up = line.toUpperCase();
        if (up.startsWith("FINAL,") || up.startsWith("MATCH,")) {
          finalPol = line.split(",")[1]?.trim() || finalPol;
        }
      }
    } else if (section === "general" && !line.startsWith("#") && !line.startsWith(";")) {
      const idx = line.indexOf("=");
      if (idx > 0 && line.slice(0, idx).trim().toLowerCase() === "dns-server") {
        const val = line.slice(idx + 1).trim();
        if (val && val.toLowerCase() !== "system") dns = val.split(",")[0].trim();
      }
    } else if (section === "host" && !line.startsWith("#") && !line.startsWith(";") && line.includes("=")) {
      hosts++;
    }
  }
  return {rules, groups, hosts, dns, finalPol, size: bytes((text || "").length)};
}

function renameDocumentDialog(doc) {
  const field = input("text", "Новое название.conf", doc.name);
  dialog("Переименовать конфигурацию", [["Новое название файла", field]], async () => {
    const res = await act({action: "rename-document", name: doc.name, value: field.value.trim()}, "Конфигурация переименована", true);
    if (editing === doc.name && res?.name) editing = res.name;
    return res;
  });
}

function configurations() {
  const s = model.settings;
  const configs = s.documents || [];
  const modules = s.modules || [];
  const doc = [...configs,...modules].find(item => item.name === editing);
  if (doc) return editDocument(doc);
  const docs = configs.map(file => {
    const selected = file.name === s.activeDoc;
    const info = summarizeConf(file.text);
    const choose = button(selected ? "Активна" : "Использовать", () =>
      run({action:"active-document",name:file.name}, `Активная конфигурация: ${file.name}`, true),
      selected ? "primary" : undefined);
    choose.disabled = selected || current.running;
    const delBtn = button("×", () =>
      confirmAction("Удалить конфигурацию?", file.name, {action: "delete-document", name: file.name}), "icon");
    delBtn.title = "Удалить конфигурацию";
    delBtn.disabled = selected && current.running;
    const meta = [
      `Групп: ${info.groups}`,
      `Правил: ${info.rules}`,
      `Финал: ${info.finalPol}`,
      `DNS: ${info.dns}`,
      info.size
    ].join(" · ");
    return children(element("div", undefined, "cfg-card" + (selected ? " active" : "")),
      children(element("div", undefined, "cfg-card-top"),
        children(element("div", undefined, "cfg-card-info"),
          children(element("div", undefined, "cfg-card-title"),
            element("strong", file.name),
            ...(selected ? [element("span", "Активна", "proto-pill")] : [])),
          element("small", meta, "muted")),
        children(element("div", undefined, "actions"),
          ...(!selected ? [choose] : []),
          button("Открыть", () => openDoc(file.name)),
          button("DNS", () => editDNS(file)),
          button("✎", () => renameDocumentDialog(file), "icon"),
          button("Копия", () => duplicateDocument(file)),
          button("Экспорт", () => download(file)),
          delBtn)));
  });

  const result = [
    panel(`Конфигурации (${configs.length})`, ...(docs.length ? docs : [element("p","Импортируйте файл Shadowrocket .conf или создайте новый файл.","empty")]))
  ];

  if (modules.length) {
    const extra = modules.map(file => {
      const script = file.name.toLowerCase().endsWith(".js");
      const toggle = button(file.enabled ? "Выключить" : "Включить", () => run({
        action:"document",name:file.name,text:file.text,enabled:!file.enabled
      }));
      toggle.disabled = script || current.running;
      return children(element("div",undefined,"item"),children(element("div"),element("strong",file.name),
        element("small",script ? "Сохранённый скрипт" : file.enabled ? "Модуль включён" : "Модуль выключен")),
        children(element("div",undefined,"actions"),
          button("Открыть",() => openDoc(file.name)),
          button("✎", () => renameDocumentDialog(file), "icon"),
          toggle,
          button("×", () => confirmAction("Удалить файл?", file.name, {action: "delete-document", name: file.name}), "icon")));
    });
    result.push(panel(`Модули и скрипты (${modules.length})`, ...extra));
  }
  result.push(...diagnostics());
  return result;
}

function diagnostics() {
  const result = [];
  if (model.issues?.length) {
    result.push(panel("Требуют проверки",element("div",model.issues.join("\n"),"diagnostic error")));
  }
  if (model.warnings?.length) {
    result.push(panel("Совместимость",element("div",model.warnings.join("\n"),"diagnostic")));
  }
  return result;
}

function editDocument(doc) {
  const switchMode = button(showSource ? "К настройкам файла" : "Исходный текст",() => {
    showSource = !showSource;
    render();
  });
  const actions = children(element("div",undefined,"actions"),button("Назад",() => openDoc(null)),
    switchMode,button("Переименовать",() => renameDocumentDialog(doc)),button("Дублировать",() => duplicateDocument(doc)),button("Экспорт",() => download(doc)));
  const isScript = doc.name.toLowerCase().endsWith(".js");
  switchMode.hidden = isScript;
  const header = panel(doc.name,actions);
  if (showSource || isScript) {
    const field = element("textarea",undefined,"source");
    field.value = doc.text;
    field.setAttribute("aria-label","Исходный текст файла");
    const save = button("Сохранить текст",() => run({action:"document",name:doc.name,text:field.value,enabled:doc.enabled},
      current.running ? "Файл сохранён. Переподключитесь для применения" : "Файл сохранён"),"primary");
    return [header,panel(undefined,field,save),...diagnostics()];
  }
  const lines = doc.text.split("\n");
  const searchable = input("search","Поиск по правилам");
  const container = element("div",undefined,"table-wrap");
  const add = button("Добавить правило",() => editRule(doc,null));
  const list = panel("Правила",children(element("div",undefined,"toolbar"),searchable,add),container);
  function filter() {
    let inRules = false;
    const rows = [];
    for (const [index,line] of lines.entries()) {
      if (/^\s*\[/.test(line)) inRules = /^\s*\[rule\]/i.test(line);
      else if (inRules && line.trim() && !/^\s*[#;]/.test(line) &&
        line.toLowerCase().includes(searchable.value.toLowerCase())) {
        const parts = line.trim().split(",");
        rows.push([parts[0],parts.length === 2 ? "" : parts[1],parts.length === 2 ? parts[1] : parts[2],
          button("Изменить",() => editRule(doc,index,line))]);
      }
    }
    container.replaceChildren(table(["Тип","Условие","Политика",""],rows));
  }
  searchable.oninput = filter;
  filter();
  const groups = panel("Группы прокси",button("Добавить группу",() => editProxyGroup(doc)));
  for (const group of model.groupDefinitions?.[doc.name] || []) {
    groups.append(children(element("div",undefined,"item"),children(element("div"),element("strong",group.name),
      element("small",group.kind+" · "+group.members.length+" в списке")),
      button("Изменить",() => editProxyGroup(doc,group))));
  }
  const networking = panel("Сеть",children(element("div",undefined,"actions"),
    button("Настроить DNS",() => editDNS(doc)),button("Добавить хост",() => editHost(doc))));
  let inHosts = false;
  for (const raw of lines) {
    const line = raw.trim();
    if (/^\[.*\]$/.test(line)) {
      inHosts = line.slice(1,-1).trim().toLowerCase() === "host";
    } else if (inHosts && !/^[#;]/.test(line) && line.includes("=")) {
      const separator = line.indexOf("=");
      const host = line.slice(0,separator).trim();
      const addresses = line.slice(separator+1).trim();
      networking.append(children(element("div",undefined,"item"),
        children(element("div"),element("strong",host),element("small",addresses)),
        children(element("div",undefined,"actions"),
          button("Изменить хост",() => editHost(doc,line,host,addresses)),
          button("Удалить хост",() => confirmAction("Удалить хост?",host,{action:"save-host",name:doc.name,id:line})))));
    }
  }
  return [header,groups,networking,list,...diagnostics()];
}

function editHost(doc, original = "", domain = "", currentAddresses = "") {
  const host = input("text","example.com",domain);
  host.required = true;
  const addresses = input("text","192.0.2.1, 2001:db8::1",currentAddresses);
  addresses.required = true;
  dialog(original ? "Изменить хост" : "Добавить хост",[["Домен",host],["IP-адреса через запятую",addresses]],() =>
    act({action:"save-host",name:doc.name,id:original,value:host.value,text:addresses.value},
      current.running ? "Хост сохранён. Переподключитесь для применения" : "Хост сохранён"));
}

function editDNS(doc) {
  const values = {};
  let inGeneral = false;
  for (const raw of doc.text.split("\n")) {
    const line = raw.trim();
    if (/^\[.*\]$/.test(line)) {
      inGeneral = line.slice(1,-1).trim().toLowerCase() === "general";
    } else if (inGeneral && !/^[#;]/.test(line) && line.includes("=")) {
      const separator = line.indexOf("=");
      const key = line.slice(0,separator).trim().toLowerCase();
      if (!Object.hasOwn(values,key)) values[key] = line.slice(separator+1).trim();
    }
  }
  const toggles = {"":"По умолчанию",true:"Включено",false:"Выключено"};
  const fields = [
    ["dns-server","Основные DNS-серверы",input("text","system, https://dns.example/dns-query",values["dns-server"])],
    ["fallback-dns-server","Резервные DNS-серверы",input("text","Серверы через запятую",values["fallback-dns-server"])],
    ["dns-direct-system","Системный DNS для прямого маршрута",select(toggles,(values["dns-direct-system"] || "").toLowerCase())],
    ["ipv6","IPv6",select(toggles,(values.ipv6 || "").toLowerCase())],
    ["prefer-ipv6","Приоритет IPv6",select(toggles,(values["prefer-ipv6"] || "").toLowerCase())]
  ];
  const initial = fields.map(([, ,field]) => field.value);
  dialog("DNS конфигурации",fields.map(([,label,field]) => [label,field]),() => {
    const dns = Object.fromEntries(fields.filter(([, ,field],index) => field.value !== initial[index])
      .map(([key,,field]) => [key,field.value]));
    if (!Object.keys(dns).length) return;
    return act({action:"save-dns",name:doc.name,dns},
      current.running ? "DNS сохранён. Переподключитесь для применения" : "DNS сохранён");
  });
}

function editProxyGroup(doc, group = {members:[],options:{},kind:"select",name:"",line:0}) {
  const name = input("text","Например, GOOGLE",group.name);
  name.readOnly = Boolean(group.line);
  const kind = select({select:"Ручной выбор",fallback:"Резервирование","url-test":"Выбор по задержке"},group.kind);
  if (!kind.value) {
    notify("Этот тип группы пока можно настроить в исходном тексте",true);
    return;
  }
  const options = group.options;
  const fields = {
    use:select({false:"Выключено",true:"Включено"},options.use || "false"),
    "policy-regex-filter":input("text","Необязательно",options["policy-regex-filter"]),
    url:input("url","https://www.gstatic.com/generate_204",options.url),
    interval:input("number","300",options.interval),
    timeout:input("number","5",options.timeout),
    tolerance:input("number","50",options.tolerance),
    select:input("number","0",options.select)
  };
  const labels = {
    use:"Серверы из подписок","policy-regex-filter":"Фильтр по имени (регулярное выражение)",
    url:"URL для проверки",interval:"Интервал, секунды",timeout:"Тайм-аут, секунды",
    tolerance:"Допуск задержки, мс",select:"Номер сервера при запуске (с нуля)"
  };
  const members = [...(group.members || [])];
  const choices = {DIRECT:"Напрямую",PROXY:"Выбранный сервер"};
  for (const profile of model.settings.profiles || []) choices[profile.id] = profile.name;
  const otherDocs = [doc,...(model.settings.modules || []).filter(file => file.enabled && file.name !== doc.name)];
  for (const file of otherDocs) {
    let proxySection = false;
    for (const line of file.text.split("\n")) {
      if (/^\s*\[/.test(line)) {
        proxySection = /^\s*\[proxy\]\s*$/i.test(line);
      } else if (proxySection && !/^\s*[#;]/.test(line) && line.includes("=")) {
        const key = line.slice(0,line.indexOf("=")).trim();
        if (key) choices[key] = key;
      }
    }
    for (const entry of model.groupDefinitions?.[file.name] || []) {
      if (entry.name !== group.name) choices[entry.name] = "Группа "+entry.name;
    }
  }
  for (const sub of model.settings.subscriptions || []) choices[sub.id] = "Подписка · "+sub.name;

  const list = element("div",undefined,"group-members");
  function showMembers() {
    list.replaceChildren();
    for (const [index,member] of members.entries()) {
      const move = offset => {
        [members[index],members[index+offset]] = [members[index+offset],members[index]];
        showMembers();
      };
      const up = button("↑",() => move(-1),"icon");
      up.disabled = index === 0;
      up.setAttribute("aria-label","Поднять "+(choices[member] || member));
      const down = button("↓",() => move(1),"icon");
      down.disabled = index === members.length-1;
      down.setAttribute("aria-label","Опустить "+(choices[member] || member));
      const remove = button("×",() => {members.splice(index,1);showMembers();},"icon");
      remove.setAttribute("aria-label","Убрать "+(choices[member] || member)+" из группы");
      list.append(children(element("div",undefined,"item"),
        element("span",choices[member] || member),children(element("div",undefined,"actions"),up,down,remove)));
    }
    const available = Object.fromEntries(Object.entries(choices).filter(([id]) => !members.includes(id)));
    const add = select({"":"Выберите участника",...available},"");
    add.setAttribute("aria-label","Добавить участника");
    const addButton = button("Добавить",() => {
      if (!add.value) return;
      if (model.settings.subscriptions?.some(sub => sub.id === add.value)) fields.use.value = "true";
      members.push(add.value);
      showMembers();
    });
    addButton.disabled = true;
    add.onchange = () => { addButton.disabled = !add.value; };
    list.append(children(element("div",undefined,"actions"),add,addButton));
  }
  const selectedFields = Object.entries(fields).map(([key,node]) => [labels[key],node]);
  dialog(group.line ? "Настроить группу "+group.name : "Добавить группу",
    [["Название",name],["Тип",kind]],() => {
      const values = {...options};
      for (const [key,node] of Object.entries(fields)) {
        if (!node.parentElement.hidden) values[key] = node.value;
      }
      if (values.use === "false" && options.use === undefined) delete values.use;
      return act({action:"save-group",name:doc.name,group:{...group,name:name.value,kind:kind.value,members,options:values}},
        current.running ? "Группа сохранена. Переподключитесь для применения" : "Группа сохранена");
    });
  const form = $("modal-fields");
  form.append(element("h3","Участники"),list);
  for (const [label,node] of selectedFields) {
    form.append(children(element("label",undefined,"dialog-field"),element("span",label),node));
  }
  kind.onchange = () => {
    fields.url.parentElement.hidden = fields.interval.parentElement.hidden = kind.value === "select";
    fields.timeout.parentElement.hidden = kind.value !== "fallback";
    fields.tolerance.parentElement.hidden = kind.value !== "url-test";
    fields.select.parentElement.hidden = kind.value === "url-test";
  };
  kind.onchange();
  showMembers();
}

function editRule(doc,index,line = "DOMAIN-SUFFIX,,DIRECT") {
  const columns = line.trim().split(",");
  const simpleFinal = columns.length === 2 && /^(FINAL|MATCH)$/i.test(columns[0]);
  const kind = input("text","DOMAIN-SUFFIX",columns[0]);
  const value = input("text","example.com",simpleFinal ? "" : columns[1] || "");
  const policy = input("text","DIRECT, PROXY, REJECT или группа",simpleFinal ? columns[1] : columns[2] || "");
  const flags = input("text","no-resolve",columns.slice(3).join(","));
  dialog("Правило",[["Тип",kind],["Условие",value],["Политика",policy],["Параметры",flags]],async () => {
    const type = kind.value.trim().toUpperCase();
    const final = type === "FINAL" || type === "MATCH";
    if (!type || !policy.value.trim() || !final && !value.value.trim()) throw new Error("Заполните тип, условие и политику");
    const rule = [type,...(final ? [] : [value.value.trim()]),policy.value.trim(),...(flags.value.trim() ? [flags.value.trim()] : [])].join(",");
    const lines = doc.text.split("\n");
    if (index !== null) lines[index] = rule;
    else {
      const first = lines.findIndex(row => /^\s*\[rule\]\s*$/i.test(row));
      if (first < 0) lines.push("","[Rule]",rule);
      else lines.splice(first+1,0,rule);
    }
    await act({action:"document",name:doc.name,text:lines.join("\n"),enabled:doc.enabled},
      current.running ? "Правило сохранено. Переподключитесь для применения" : "Правило сохранено");
  });
}
