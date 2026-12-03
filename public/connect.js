"use strict";

const elements = {
  qr: document.getElementById("connectionQr"),
  state: document.getElementById("connectionState"),
  address: document.getElementById("connectionAddress"),
  network: document.getElementById("connectionInterface"),
  ws: document.getElementById("connectionWs"),
  hint: document.getElementById("connectionHint"),
  dashboard: document.getElementById("dashboardLink"),
  manualCode: document.getElementById("manualCode"),
  manualExpiry: document.getElementById("manualExpiry"),
  pending: document.getElementById("pendingPairings"),
  devices: document.getElementById("trustedDevices"),
  qrSource: "/api/connection-qr.svg"
};

let lastPairingSignature = "";

async function refresh() {
  try {
    const response = await fetch("/api/connection-info", { cache: "no-store" });
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    const info = await response.json();
    elements.state.textContent = info.phoneReachable ? "手机可连接" : "仅本机可用";
    elements.address.textContent = info.wsUrl;
    elements.network.textContent = `网卡：${info.interfaceName} · ${info.address}`;
    elements.ws.textContent = info.wsUrl;
    elements.dashboard.href = info.httpUrl;
    elements.qr.src = `${elements.qrSource}?t=${Date.now()}`;
    elements.manualCode.textContent = info.pairing?.manualCode || "------";
    elements.manualExpiry.textContent = info.pairing
      ? `有效至 ${new Date(info.pairing.expiresAt).toLocaleTimeString("zh-CN", { hour12: false })}`
      : "安全配对未启用";
    elements.hint.textContent = info.phoneReachable
      ? "扫码可自动完成安全配对；手动输入地址时还需要填写六位令牌。"
      : "没有检测到可用于手机连接的局域网 IPv4 地址。";
    await refreshPairing();
  } catch (error) {
    elements.state.textContent = "连接信息读取失败";
    elements.address.textContent = "--";
    elements.network.textContent = error.message;
    elements.ws.textContent = "--";
    elements.hint.textContent = "请重新启动电脑端程序。";
    elements.manualCode.textContent = "------";
    elements.qr.removeAttribute("src");
  }
}

async function refreshPairing() {
  const response = await fetch("/api/pairing", { cache: "no-store" });
  if (!response.ok) return;
  const data = await response.json();
  const signature = JSON.stringify({
    pending: data.pending,
    devices: data.devices,
    pairing: data.pairing
  });
  if (signature === lastPairingSignature) return;
  lastPairingSignature = signature;
  renderPending(data.pending || []);
  renderDevices(data.devices || []);
}

function renderPending(items) {
  elements.pending.replaceChildren();
  if (!items.length) {
    elements.pending.textContent = "暂无待确认设备";
    return;
  }
  for (const item of items) {
    const row = document.createElement("div");
    row.className = "security-item";
    row.innerHTML = `<div><strong></strong><small></small></div>`;
    row.querySelector("strong").textContent = item.deviceName;
    row.querySelector("small").textContent = `${item.remote} · ${new Date(item.createdAt).toLocaleTimeString("zh-CN", { hour12: false })}`;
    row.append(
      actionButton("拒绝", () => pairingAction("deny", item.requestId)),
      actionButton("允许", () => pairingAction("approve", item.requestId), true)
    );
    elements.pending.append(row);
  }
}

function renderDevices(items) {
  elements.devices.replaceChildren();
  if (!items.length) {
    elements.devices.textContent = "暂无可信设备";
    return;
  }
  for (const item of items) {
    const row = document.createElement("div");
    row.className = "security-item";
    row.innerHTML = "<div><strong></strong><small></small></div>";
    row.querySelector("strong").textContent = item.name;
    row.querySelector("small").textContent = `最近连接 ${new Date(item.lastSeenAt).toLocaleString("zh-CN", { hour12: false })}`;
    row.append(actionButton("移除", () => removeDevice(item.id)));
    elements.devices.append(row);
  }
}

function actionButton(label, action, primary = false) {
  const button = document.createElement("button");
  button.type = "button";
  button.textContent = label;
  if (primary) button.className = "primary";
  button.addEventListener("click", action);
  return button;
}

async function pairingAction(action, requestId) {
  await fetch(`/api/pairing/${action}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ requestId })
  });
  lastPairingSignature = "";
  await refreshPairing();
}

async function removeDevice(id) {
  await fetch("/api/devices/remove", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ id })
  });
  lastPairingSignature = "";
  await refreshPairing();
}

refresh();
setInterval(refresh, 5000);
