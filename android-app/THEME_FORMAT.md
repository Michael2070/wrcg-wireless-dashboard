# PACENOTE WRCG 主题格式 1

本文档定义 1.1.4 起使用的内置 Canvas 主题格式。主题文件由统一渲染器解析，实际仪表和主题预览必须使用同一份主题定义与渲染器。

## 1.1.4 范围

- 1.1.4 只加载应用内 `assets/themes/` 中的内置主题。
- 不提供用户主题导入、导出、文件选择器或外部存储权限。
- `theme-schema-v1.json` 是未来开放制作和导入时使用的正式结构基线。
- 修改现有字段语义需要提升 `schemaVersion`，不能静默改变旧主题含义。

## 文件结构

```text
app/src/main/assets/themes/
├─ catalog.json
├─ 06-converging.json
└─ core-gear.json
```

`catalog.json` 决定内置主题的显示顺序：

```json
{
  "schemaVersion": 1,
  "themes": [
    "06-converging.json",
    "core-gear.json"
  ]
}
```

主题必须具有唯一、稳定的 ID。内置主题使用 `builtin.*` 命名空间：

```text
builtin.06
builtin.core
```

用户主题启用后应使用独立命名空间，例如 `user.rally-night`。

## 基本结构

```json
{
  "schemaVersion": 1,
  "id": "user.example-theme",
  "name": "示例主题",
  "description": "主题说明",
  "author": "作者名",
  "background": "#050708",
  "palette": {
    "text": "#EEF3F6"
  },
  "layers": []
}
```

必填字段：

- `schemaVersion`：当前固定为 `1`
- `id`：稳定且唯一的主题 ID
- `name`：主题选择页显示名称
- `description`：简短说明
- `background`：全屏背景色
- `palette`：颜色令牌
- `layers`：至少一个绘制图层

## 坐标和尺寸

所有坐标、宽高、字号和间距均使用 `0～1` 的归一化值：

- `x`、`width` 相对屏幕宽度
- `y`、`height`、`size` 相对屏幕高度
- 状态图层的 `dotX`、`dotY` 使用屏幕高度作为基准

渲染器必须适配横屏和任意分辨率，不得依赖固定像素位置。重要内容应位于屏幕边缘约 2% 的安全区内。

## 颜色

颜色支持：

- `#RRGGBB`
- `#AARRGGBB`

图层颜色可以填写颜色值，也可以引用 `palette` 中的颜色令牌。主题应优先使用 `palette`，便于统一变体和后续编辑器管理。

## 图层顺序

`layers` 按数组顺序绘制，后定义的图层覆盖先定义的图层。推荐顺序：

1. 背景装饰
2. 转速灯柱和区域
3. 分隔线
4. 挡位和文本
5. 读数
6. 状态
7. 红转覆盖效果

## 支持的数据绑定

| 绑定 | 类型 | 说明 |
|---|---|---|
| `rpm` | 数值 | 当前发动机转速 |
| `speed` | 数值 | 当前车辆速度 |
| `gear` | 文本 | 当前挡位 |
| `stageTime` | 数值 | 当前赛段计时，单位毫秒 |

主题只能显示 App 提供的真实数据和明确标注的派生状态。不得在主题文件中嵌入模拟遥测数据或自行推测缺失字段。

## 数值格式

| 格式 | 示例 |
|---|---|
| `integer` | `6200` |
| `speed3` | `142`，不足三位补零 |
| `rpm4` | `6200`，不足四位补零 |
| `stageTime` | `01'02''249` |
| `gear` | `4`、`N`、`R` |

## 图层类型

### `rect`

用于背景色块、灯柱、中央红色区域、分隔线和红转覆盖。

```json
{
  "type": "rect",
  "x": 0.3333334,
  "y": 0.0,
  "width": 0.1666666,
  "height": 1.0,
  "activation": {
    "type": "threshold",
    "index": 0
  },
  "fillInactive": "inactive",
  "fillActive": "mid",
  "fillRedline": "redline",
  "fillRedlineAlt": "redlineDim"
}
```

静态矩形使用 `fill`。

激活方式：

- `threshold`：达到 `index` 对应的转速阈值后使用 `fillActive`
- `redline-flash`：仅在红转闪烁的亮相位绘制

`index` 含义：

- `0`：第一转速分界
- `1`：第二转速分界
- `2`：第三转速分界

红转状态：

- `fillRedline`：闪烁亮相位颜色
- `fillRedlineAlt`：闪烁暗相位颜色
- `redlineFlashGated: true`：关闭爆闪或指定挡位不爆闪时，保持在 `fillRedlineAlt`
- 未提供 `fillRedline` 时，灯柱在红转时继续使用 `fillActive`

### `text`

用于挡位、转速、速度和其他单行文本。

```json
{
  "type": "text",
  "binding": "gear",
  "format": "gear",
  "x": 0.5,
  "y": 0.5,
  "vertical": "fit-height",
  "size": 0.8,
  "align": "center",
  "color": "accent",
  "redlineColor": "gearRedline",
  "font": "condensed-bold"
}
```

垂直定位：

- `baseline`：`y` 是文字基线
- `center`：`y` 是文字中心
- `fit-height`：`size` 是目标文字高度，自动计算字号

对齐方式：`left`、`center`、`right`。

字体样式：`condensed-bold`、`sans`。

可选 `prefix`、`suffix`、`letterSpacing` 和 `shadow`。

```json
{
  "shadow": {
    "color": "#000000",
    "radius": 0.032,
    "dy": 0.0096
  }
}
```

### `readout`

用于“数值 + 单位标签”组合。

```json
{
  "type": "readout",
  "binding": "speed",
  "format": "speed3",
  "x": 0.852,
  "top": 0.62651,
  "bottom": 1.0,
  "valueSize": 0.14,
  "labelSize": 0.034,
  "gap": 0.011,
  "valueColor": "text",
  "labelColor": "muted",
  "label": "KM/H",
  "font": "condensed-bold"
}
```

`top` 和 `bottom` 定义读数区域的垂直范围，数值与标签在该区域内整体居中。

### `status`

用于连接状态点和连接文字。

```json
{
  "type": "status",
  "fontSize": 0.03,
  "minFontSizePx": 10,
  "dotX": 0.021,
  "dotY": 0.9745,
  "dotRadius": 0.0078,
  "labelColor": "muted",
  "liveColor": "low",
  "connectingColor": "mid",
  "offlineColor": "redline",
  "font": "sans"
}
```

连接状态颜色必须保持语义一致：

- `LIVE`：绿色
- `CONNECT`：黄色
- 其他或拒绝：红色

## 红转效果

红转由 App 计算并传给渲染器，主题不自行判断爆闪频率。

渲染器提供：

- 是否进入红转
- 是否允许爆闪
- 当前闪烁亮/暗相位

主题可以决定红转表现在灯柱、中央挡位区或全屏覆盖层，但不得改变实际爆闪触发转速或 5/6 挡禁闪规则。

## 赛前和赛后页面

赛段长度和赛段用时全屏页面属于公共比赛状态，由仪表视图统一绘制，不属于主题主体图层。主题不得覆盖这些页面。

## 性能要求

- 主题解析只允许在加载时执行。
- 每帧不得读取文件、解析 JSON或创建位图。
- 单主题建议不超过 128 个绘制图层。
- 避免大面积重复透明层和多层全屏覆盖。
- 动画由 App 状态驱动，不允许主题自带高频计时器。

## 安全要求

未来开放导入后仍必须遵守：

- 主题包不得包含 JavaScript、DEX、APK、SO 或其他可执行代码。
- 不得访问网络或外部文件路径。
- 不得使用绝对路径或包含 `..` 的资源路径。
- 解析器必须设置文件、解压大小、图片数量和分辨率上限。
- 格式错误或版本不兼容时必须保留当前主题并回退到默认主题。

## 新增内置主题

1. 复制现有主题文件作为模板。
2. 设置新的 `id`、名称和说明。
3. 使用归一化坐标完成横屏布局。
4. 验证浅色、深色系统模式下主题外观不受系统主题影响。
5. 验证普通、红转、关闭爆闪、5/6 挡禁闪、连接状态和赛段计时。
6. 将文件名加入 `catalog.json`。
7. 运行 `npm test` 和 Android Lint。
8. 使用 `theme-schema-v1.json` 校验 JSON。

## 验收清单

- [ ] `schemaVersion` 为 `1`
- [ ] 主题 ID 唯一且稳定
- [ ] 所有坐标和尺寸位于规定范围
- [ ] 颜色可由 Android 正确解析
- [ ] 实际仪表和主题预览外观一致
- [ ] 不同分辨率下无裁切和重叠
- [ ] 红转亮暗相位正确
- [ ] 关闭爆闪和 5/6 挡禁闪规则正确
- [ ] 连接状态语义正确
- [ ] 不包含模拟遥测或外部资源
