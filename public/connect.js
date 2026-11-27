"use strict";

const elements = {
  qr: document.getElementById("connectionQr"),
  state: document.getElementById("connectionState"),
  address: document.getElementById("connectionAddress"),
  network: document.getElementById("connectionInterface"),
  ws: document.getElementById("connectionWs"),
  hint: document.getElementById("connectionHint"),
  dashboard: document.getElementById("dashboardLink"),
  qrSource: "/api/connection-qr.svg"
};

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
    elements.hint.textContent = info.phoneReachable
      ? "若手机无法访问，请关闭手机 VPN，并确认 Windows 防火墙已允许专用网络。"
      : "没有检测到可用于手机连接的局域网 IPv4 地址。";
  } catch (error) {
    elements.state.textContent = "连接信息读取失败";
    elements.address.textContent = "--";
    elements.network.textContent = error.message;
    elements.ws.textContent = "--";
    elements.hint.textContent = "请重新启动电脑端程序。";
    elements.qr.removeAttribute("src");
  }
}

refresh();
setInterval(refresh, 5000);
