# PACENOTE WRCG Android App

1.1.4 原生 Android Canvas 仪表，通过加密 WebSocket 接收电脑端转发遥测。

## 安装

正式签名 APK：

```text
app\build\outputs\apk\release\app-release.apk
```

可以直接复制到手机安装；Android 需要允许当前文件管理器或浏览器“安装未知应用”。Release APK 使用本地 `developer-signing` 中的个人开发证书签名。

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

应用会自动补上 `ws://`、`8787` 和 `/ws`。首次手动连接还必须在手机端输入电脑连接页显示的六位令牌，并在电脑端允许配对。

## 交互

- 启动为竖屏首页，连接与设置不会影响驾驶画面
- 除仪表盘和主题全屏预览外，页面使用 Material 3，并自动适配 Dynamic Color 和系统深浅色模式
- 非点击内容区使用无描边 24dp 圆角填充卡片；所有按钮使用无阴影胶囊造型并统一文字样式
- 设置入口使用与主页一致的高度、间距和按钮样式，不显示箭头；“转数与效果”使用完整 Material Slider 界面
- 自适应应用图标支持系统深浅色、Dynamic Color，并提供 Android 13 单色主题图标
- 点击“进入仪表盘”切横屏，返回键回首页
- 设置只在竖屏首页进入，表盘不再响应双指手势
- “表盘主题”为独立页面，每个主题有预览，可进入与仪表盘一致的全屏横屏驾驶预览后再选用
- 扫码不可用时仍可手动输入 IP、IP:端口或完整 `ws://` 地址
- 扫码由内置 ZXing 界面完成，不依赖 Google Play 服务
- 扫码使用一次性高熵配对密钥；手动连接还需输入电脑端显示并批准的一次性六位令牌
- 完成配对后，设备密钥保存在 Android Keystore 加密存储中
- 未连接时监听带 ECDSA 签名的发现包，只自动连接可信记录匹配的电脑
- 无感连接保持竖屏主页，不自动进入仪表盘；只有用户主动点击后才切换横屏遥测
- 主页标题右侧状态点会显示连接正常、高延迟/网络波动或连接被拒绝
- “连接设置 > 可信设备”支持查看、重命名和撤销可信电脑
- 非仪表页面统一左上角标题和 WindowInsets 安全区；进入时旧页居中缩小、新页从右进入，返回动画反向播放
- 设置子页面使用页面栈，可信设备等二级页面返回时会回到连接设置而不是设置首页
- 按钮按压后移出有效区域会取消本次点击

## 主题

- `06 · 汇聚转速`：六根无间隙汇聚灯柱和超大挡位
- `CORE · 中央挡位`：无间隙汇聚灯柱、纯黑未点亮背景、中央红色挡位核心区、实时计时、转速和轮速
- 所有主题共享 5/6 挡不爆闪和全屏沉浸模式；CORE 的红转爆闪只作用于中央红色挡位区
- 两个主题均由 `assets/themes/` 中的 JSON 定义，并共用同一个 Canvas 渲染器
- 主题格式、坐标规则、颜色、图层类型、数据绑定和验收标准见 [THEME_FORMAT.md](THEME_FORMAT.md)
- 机器可校验格式定义见 [theme-schema-v1.json](theme-schema-v1.json)
- 1.1.4 只支持内置主题，不提供导入、导出或外部主题文件权限

## Beta 赛段显示

- 发车前只显示当前赛段总长度
- 赛段中恢复常规仪表
- 完赛后闪烁显示总用时 `00'00''000`

## 构建

使用 Android Studio 打开 `android-app`，或在本目录把 `JAVA_HOME` 指向 Android Studio 自带的 JBR 后执行：

```powershell
$env:JAVA_HOME = "<Android Studio 安装目录>\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat assembleRelease
```

也可以直接双击 `build-apk.cmd`。

APK 输出：

```text
app\build\outputs\apk\release\app-release.apk
```
