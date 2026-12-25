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

