# WRCG 无线仪表盘

电脑接收 WRCG 遥测，通过本地 WebSocket 转发，原生 Android App 或浏览器显示赛车仪表。

原生 Android Canvas 版本位于 `android-app/`，构建后可生成调试 APK。

```text
WRCG UDP :20777 -> 电脑 EXE :8787 -> Wi-Fi -> Android App
```

项目只处理局域网内的本地遥测，不上传账号、设备地址或驾驶数据。详情见 [隐私说明](PRIVACY.md)。

APEX 指针仪表、竖屏入口和毛玻璃视觉参考并改编自 [jhon326 的 Android 分支](https://github.com/jhon326/wrcg-wireless-dashboard-forandroid)。第三方组件说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 1.0.7-beta

- 提供无需安装 Node.js 的 Windows 单文件桌面程序 `dist/WRCG-Dash-Desktop.exe`
- 桌面程序内嵌仪表网页和 Node.js 运行时，启动后自动打开扫码连接页
- 电脑端根据首选 WLAN/以太网地址生成手机连接二维码
- 首次启动自动备份并启用 WRCG 遥测；游戏运行时不会修改配置文件
- 桌面程序会把原始遥测样本写入 `%LOCALAPPDATA%\WRCG Dash\captures`
- Android 常态为竖屏快速连接主页，进入仪表后才切换横屏
- 实际仪表和主题预览使用沉浸式全屏；主页、设置和主题页保留系统状态栏并避开刘海/挖孔区域
- 主页、设置和主题页的返回动画统一为向右滑出
- Android 首页支持手动地址、系统扫码器扫码和主题选择
- 三种内置主题：06 汇聚转速、APEX 指针仪表、RIG 四轮遥测
- 主题页使用独立预览卡片，可进入与仪表盘一致的全屏横屏模拟预览
- RIG 主题显示上置转速灯条、真实速度、挡位、转向角和四轮速度/打滑/腾空状态
- 赛前自动显示赛段总长度，赛段结束闪烁显示 `00'00''000` 格式总用时
- 赛段长度、赛段用时、轮胎打滑和轮胎腾空均可在设置中独立开关
- 六根贯穿全屏高度的竖柱均分屏幕，左右各三根，按外侧、中间、内侧顺序向中心汇聚点亮
- 点亮后的竖柱使用完全不透明颜色，红转时六柱同步转为不透明红色
- 挡位文字视觉高度约等于屏幕高度的 80%
- 目标 30 Hz 转发；RPM 不再插值延迟，达到 88% 后触发高频红色爆闪
- 支持全屏和屏幕常亮
- 浏览器断线自动重连，并显示连接与网络延迟
- WRCG UDP `20777` 监听，支持 JSON 格式遥测输入
- 已根据 Rally1 混动完整赛段样本适配 280 字节结构，可读取真实速度、赛段计时/距离/长度、四轮速度、RPM、挡位、油门、刹车、离合和转向
- 混动电量、电机功率和原生涡轮状态未在本代 WRCG 遥测中出现，因此当前不作为真实字段显示
- 保留同引擎 WRC 96 字节结构作为兼容后备；字段超出合理范围时不会强行采用
- WRCG 实时数据会自动按约 10 包/秒采样到 `.captures/`，便于核对混动与涡轮字段
- 内置动态模拟数据，没有游戏时也能检查界面和手机延迟
- 模拟模式使用 6 挡连续拉转和制动降挡节奏，每挡末段进入红转；60 秒内约出现 18 次红转和 28 次挡位变化
- PWA 安装与离线界面外壳

## 普通用户启动

把以下文件发送给另一台 Windows 10/11 64 位电脑：

- `dist/WRCG-Dash-Desktop.exe`
- `dist/使用说明.txt`
- 手机端 `dist/WRCG-Dash-1.0.7-beta-debug.apk`

先启动一次 WRCG 以生成配置，完全退出游戏，再双击 `WRCG-Dash-Desktop.exe`。程序会自动启用遥测并打开扫码连接页；手机 App 首页点击“扫码连接”即可直接读取地址。

程序首次联网时，Windows 防火墙可能弹出提示。请允许它在“专用网络”上通信，否则同一局域网内的手机无法连接。

当前 EXE 没有商业代码签名证书，Windows 可能显示“未知发布者”。这不影响功能，但系统中可能出现 SmartScreen 提示。

## 源码版一键启动

面向已经安装 Node.js 20 或更高版本和 Android Studio 开发环境的用户。双击项目根目录的：

```powershell
.\一键启动-WRCG仪表盘.cmd
```

脚本会使用当前源码启动桌面服务、自动配置 WRCG 遥测并打开扫码连接页。原有的 `start.cmd` 和 `start.ps1` 仍可使用。

也可以从终端运行：

```powershell
npm install
npm run start:desktop
```

启动后访问：

- 本机扫码页：`http://127.0.0.1:8787/connect`
- 本机仪表：`http://127.0.0.1:8787`
- 手机：使用启动时打印的局域网地址，例如 `http://192.168.1.100:8787`

手机和电脑需要连接同一个 Wi-Fi。首次启动时，如果 Windows 防火墙弹窗出现，请允许 Node.js 在“专用网络”上通信。

启动日志会标注网卡名称。手机应使用带有 `(WLAN)`、`(Wi-Fi)` 或 `(Ethernet)` 的地址；带有“虚拟网卡”标记的地址通常来自 VPN、Wintun 或代理软件，手机无法直接访问。

如果知道电脑 WLAN 地址后仍无法打开：

1. 确认手机没有连接另一个 Wi-Fi，并暂时关闭手机 VPN。
2. 在电脑上确认 `http://电脑WLAN地址:8787/healthz` 返回 `{"ok":true}`。
3. 检查无线网络是否开启了“访客隔离”或“AP 隔离”；这两种模式会禁止同一 Wi-Fi 内的设备互访。
4. 如果网络无法解除隔离，可以让手机开启热点，电脑连接该热点后使用新显示的 WLAN 地址。

没有游戏数据时，仪表会运行模拟模式。

## Android 快速连接与主题

1. 手机首页填写地址，或点击“扫码连接”调用 Android 系统二维码扫描器。
2. 点击“进入表盘”切换到横屏仪表。
3. 返回键回到竖屏首页；仪表界面不再响应双指设置手势。
4. 首页“表盘主题”进入独立主题页。点击标题或预览图会进入模拟驾驶预览，点击“使用此主题”保存选择。
5. 设置只从竖屏首页进入，包含转数与效果、连接设置、延迟检查。

二维码扫描使用内置 ZXing 扫码界面，不依赖 Google Play 服务；手动输入地址仍可作为回退。

### Android 界面规范

- 实际仪表盘和主题预览使用沉浸式全屏。
- 主页、设置和主题页必须保留系统状态栏，并使用 WindowInsets 安全区避开状态栏与刘海/挖孔区域。
- 非仪表页面统一使用左上角标题，不添加“返回”“关闭”等导航按钮，返回统一使用系统返回手势。
- 页面退出统一向右滑出；主页不拦截返回，由 Android 预测性返回提供应用到桌面的动画。
- 按钮必须提供完整文字空间；按压后移出按钮区域即取消点击。

## 构建 Windows EXE

构建需要 Windows 和 Node.js 20 或更高版本，运行 EXE 的电脑不需要 Node.js。

```powershell
npm install
npm run build:desktop
```

构建脚本会：

1. 把 `public/` 页面资源嵌入 JavaScript 包。
2. 使用 Node.js SEA 生成独立运行时。
3. 注入桌面程序并自动执行健康检查。
4. 输出 `dist/WRCG-Dash-Desktop.exe`、`dist/使用说明.txt` 和 `dist/desktop-build.json`。

`desktop-build.json` 记录构建版本、文件大小和 SHA-256。当前构建产物是 x64 程序。

## 启用 WRCG 遥测

桌面 EXE 和源码版一键启动脚本会自动完成下面的配置。只有需要手动修复配置时，才需要执行本节命令。

先退出 WRCG，然后在项目目录运行：

```powershell
.\tools\configure-wrcg.cmd -Enable
```

脚本会备份原配置，然后设置：

```text
WRC.Telemetry.EnableTelemetry = true
WRC.Telemetry.TelemetryAdress = "127.0.0.1"
WRC.Telemetry.TelemetryPort = 20777
WRC.Telemetry.TelemetryRate = 30
```

查看状态：

```powershell
.\tools\configure-wrcg.cmd -Status
```

关闭遥测：

```powershell
.\tools\configure-wrcg.cmd -Disable
```

配置修改后启动 WRCG 并进入一个赛段。电脑端收到数据后，页面右上角状态会变化：

- `实时数据`：数据格式已识别，仪表直接更新
- `原始采集`：WRCG 数据已经到达，但该版本二进制字段尚未映射，服务正在录制样本

## 遥测字段普查

在决定新仪表元素前，可以先用功能完整的 Rally1 混动赛车完成一次全量字段普查。普查脚本会直接监听 UDP `20777`，无损记录整条赛段的每一个数据包，不经过仪表服务的采样和插值。

先关闭 WRCG 无线仪表盘、桌面 EXE 以及其他占用 `20777` 的程序，然后双击：

```text
抓取-WRCG遥测字段.cmd
```

脚本会自动把 WRCG 临时设置为默认 `60 Hz` 遥测，并开始监听。随后启动 WRCG，选择 Rally1 混动赛车完整跑一个赛段。跑完后切回控制台：

- 直接按 Enter 或输入 `q`：结束并生成报告
- `b`：标记混动放电
- `r`：标记回收充电
- `t`：标记涡轮介入
- `s`：标记换挡
- `n 文字说明`：添加自定义标记

也可以从终端运行：

```powershell
npm run survey:wrcg

# 例如完整抓取最多 10 分钟
npm run survey:wrcg -- --duration 600 --track "测试赛段"
```

结果默认保存在 `.captures/survey-时间/`：

- `report.md`：字段普查结论和候选偏移排行
- `packets.jsonl`：全部原始 UDP 包
- `decoded.csv`：当前解析器逐包结果
- `float32.csv`、`u32.csv`、`u16.csv`、`u8.csv`：各偏移统计与驾驶输入相关性
- `summary.json`：机器可读汇总

报告会把数据分为“当前已映射”“驾驶推算”和“原始候选”。偏移范围或相关性强并不等于字段已经确认，尤其不能仅凭候选数据判断电机功率或原生涡轮压力。重新分析已有普查：

```powershell
node tools/wrcg-field-survey.js analyze .captures/survey-xxxx
```

普查设置的 `60 Hz` 只会影响本次测试；再次启动桌面 EXE 时会恢复为 `30 Hz`。

## 关于 WRCG 二进制适配层

KT Racing 的游戏支持原生 UDP 输出，但没有官方稳定的二进制字段文档。当前解析器已根据真实 Rally1 赛段确认主要车辆字段，并加入数值范围校验。280 字节包中的关键赛段映射为：

```text
offset 4  = 赛段计时（秒）
offset 8  = 赛段距离（米）
offset 12 = 赛段长度（千米）
offset 28 = 真实速度（米/秒）
```

赛段进度由 `偏移8 / (偏移12 × 1000)` 计算。其他版本如果包布局不同，解析器会拒绝该包并进入原始采集模式，不会用错误字段冒充真实数据。

完整 Rally1 混动测试中，现有 KERS 偏移 `160/164` 全程为零，未发现可信的电机功率、电池 SOC 或原生涡轮压力通道。因此 1.0.7-beta 不绘制混动 Boost、充电边缘或涡轮状态。

WRCG 数据接入后，`.captures/` 下会出现类似文件：

```text
wrcg-2026-11-11T13-33-55-019Z.packets.jsonl
```

每行包含时间、来源地址、包长度和原始数据。下一步可根据真实赛段样本完成字段映射，然后把解析结果接入现有的 `normalizeTelemetry()` 数据协议，手机端不需要重写。

## 开发与测试

```powershell
npm test
```

测试覆盖遥测归一化、模拟数据、HTTP 页面、UDP 接收和 WebSocket 握手。

## 延迟诊断

连接诊断中新增以下指标：

- `网络往返`：手机发送 Ping 到收到电脑响应的完整时间。
- `遥测帧年龄`：借助双向时钟估计，当前画面数据从电脑发送到手机显示的估计年龄。
- `页面渲染`：浏览器从收到数据到完成页面更新的耗时。
- `发送积压`：电脑 WebSocket 发送缓冲区峰值和因积压丢弃的旧遥测帧数量。

如果网络往返持续高于 100 ms，而发送积压接近 0，瓶颈在 Wi-Fi 或手机网络处理；如果发送积压持续增长，说明电脑到手机链路无法及时清空 TCP 队列。

主要文件：

- `src/server.js`：HTTP、UDP 和 WebSocket 转发服务
- `src/desktop-entry.js`：桌面 EXE 启动、浏览器窗口和连接提示
- `src/wrcg-settings.js`：WRCG 配置备份与自动启用
- `src/protocol.js`：统一遥测格式与解析入口
- `src/demo.js`：模拟遥测
- `src/capture.js`：未知 WRCG 数据包采样
- `public/`：手机仪表界面
- `tools/build-desktop.js`：Windows 单文件 EXE 构建
- `tools/configure-wrcg.ps1`：WRCG 遥测配置助手
