# PACENOTE WRCG Android App

1.0.7-beta 原生 Android Canvas 仪表，通过 WebSocket 接收电脑端转发遥测。

## 安装

调试 APK：

```text
app\build\outputs\apk\debug\app-debug.apk
```

可以直接复制到手机安装；Android 需要允许当前文件管理器或浏览器“安装未知应用”。调试 APK 已使用 Android Debug 证书签名。

支持 Android 8.0（API 26）及以上。

连接 USB 并授权 ADB 后，也可以直接双击 `install-apk.cmd` 安装。

## 首次使用

1. 在电脑端运行桌面程序或源码版一键启动脚本，确保服务监听 `8787`。
2. 手机与电脑连接同一 Wi-Fi 或手机热点。
3. 启动 `PACENOTE WRCG`，点击“扫码连接”扫描电脑端二维码，或手动输入：

```text
192.168.1.100
```

也可以输入完整地址：

```text
ws://192.168.1.100:8787/ws
```

应用会自动补上 `ws://`、`8787` 和 `/ws`。

## 交互

- 启动为竖屏首页，连接与设置不会影响驾驶画面
- 点击“进入仪表盘”切横屏，返回键回首页
- 设置只在竖屏首页进入，表盘不再响应双指手势
- “表盘主题”为独立页面，每个主题有预览，可进入与仪表盘一致的全屏横屏模拟预览后再选用
- 扫码不可用时仍可手动输入 IP、IP:端口或完整 `ws://` 地址
- 扫码由内置 ZXing 界面完成，不依赖 Google Play 服务
- 非仪表页面统一左上角标题、安全区内边距和向右返回动画，不放置返回/关闭按钮
- 按钮按压后移出有效区域会取消本次点击

## 主题

- `06 · 汇聚转速`：保留六根全屏不透明转速柱和超大挡位
- `APEX · 指针仪表`：收录分支中的 270° 指针式仪表
- `RIG · 轮胎遥测`：顶部转速灯条、真实速度、挡位、转向角、四轮速度、打滑和腾空状态
- 三种主题共享红转全屏爆闪、5/6 挡不爆闪和全屏沉浸模式

## Beta 赛段显示

- 发车前只显示当前赛段总长度
- 赛段中恢复常规仪表
- 完赛后闪烁显示总用时 `00'00''000`

## 构建

使用 Android Studio 打开 `android-app`，或在本目录执行：

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat assembleDebug
```

也可以直接双击 `build-apk.cmd`。

APK 输出：

```text
app\build\outputs\apk\debug\app-debug.apk
```
