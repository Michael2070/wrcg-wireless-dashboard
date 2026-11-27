"use strict";

const dgram = require("node:dgram");
const fs = require("node:fs");
const path = require("node:path");
const readline = require("node:readline");
const { parseDatagram } = require("../src/protocol");
const { configureWrcgTelemetry } = require("../src/wrcg-settings");

const FORMAT = "wrcg-dashboard-field-survey";
const VERSION = 1;
const VIEWS = Object.freeze({
  f32: { bytes: 4, step: 4, read: (buffer, offset) => safeFloat(() => buffer.readFloatLE(offset)) },
  u32: { bytes: 4, step: 4, read: (buffer, offset) => safeNumber(() => buffer.readUInt32LE(offset)) },
  u16: { bytes: 2, step: 2, read: (buffer, offset) => safeNumber(() => buffer.readUInt16LE(offset)) },
  u8: { bytes: 1, step: 1, read: (buffer, offset) => safeNumber(() => buffer.readUInt8(offset)) }
});
const KNOWN_FIELDS = Object.freeze([
  { offset: 12, view: "f32", name: "赛段进度", unit: "0..1" },
  { offset: 100, view: "f32", name: "左前轮速", unit: "m/s" },
  { offset: 104, view: "f32", name: "右前轮速", unit: "m/s" },
  { offset: 108, view: "f32", name: "左后轮速", unit: "m/s" },
  { offset: 112, view: "f32", name: "右后轮速", unit: "m/s" },
  { offset: 116, view: "f32", name: "油门", unit: "0..1" },
  { offset: 120, view: "f32", name: "转向", unit: "输入值" },
  { offset: 124, view: "f32", name: "刹车", unit: "0..1" },
  { offset: 128, view: "f32", name: "离合", unit: "0..1" },
  { offset: 132, view: "f32", name: "挡位", unit: "挡位编号" },
  { offset: 148, view: "f32", name: "发动机 RPM", unit: "原始值 x10" },
  { offset: 160, view: "f32", name: "KERS 当前量", unit: "原始值" },
  { offset: 164, view: "f32", name: "KERS 最大量", unit: "原始值" },
  { offset: 252, view: "f32", name: "最大 RPM", unit: "原始值 x10" }
]);

async function main() {
  const options = parseArguments(process.argv.slice(2));
  if (options.help) {
    printHelp();
    return;
  }
  if (options.mode === "analyze") {
    const result = analyzeSurvey(options.input, options.outputDirectory);
    console.log(`分析完成：${result.reportPath}`);
    console.log(`数据包：${result.summary.packetCount}，观测频率：${formatNumber(result.summary.observedRateHz)} Hz`);
    return;
  }

  const result = await captureSurvey(options);
  if (result.packetCount === 0) {
    console.log("没有收到任何 UDP 数据，因此没有生成字段报告。");
    return;
  }
  const analysis = analyzeSurvey(result.directory);
  console.log("");
  console.log(`字段报告：${analysis.reportPath}`);
  console.log(`原始数据：${analysis.packetsPath}`);
  console.log(`数据包：${analysis.summary.packetCount}，观测频率：${formatNumber(analysis.summary.observedRateHz)} Hz`);
}

function parseArguments(argv) {
  if (argv[0] === "analyze") {
    if (!argv[1]) throw new Error("缺少要分析的普查目录或 packets.jsonl 路径。");
    const options = { mode: "analyze", input: argv[1], outputDirectory: null };
    for (let index = 2; index < argv.length; index += 1) {
      if (argv[index] === "--output") {
        options.outputDirectory = path.resolve(readValue(argv, ++index, "--output"));
      } else {
        throw new Error(`未知参数：${argv[index]}`);
      }
    }
    return options;
  }

  const options = {
    mode: "capture",
    port: 20777,
    outputDirectory: null,
    durationSeconds: 0,
    telemetryRate: 60,
    configure: true,
    vehicle: "Rally1 Hybrid",
    track: "",
    help: false
  };

  for (let index = 0; index < argv.length; index += 1) {
    const argument = argv[index];
    if (argument === "--help" || argument === "-h") options.help = true;
    else if (argument === "--port") options.port = readInteger(argv, ++index, argument);
    else if (argument === "--output") options.outputDirectory = path.resolve(readValue(argv, ++index, argument));
    else if (argument === "--duration") options.durationSeconds = readInteger(argv, ++index, argument);
    else if (argument === "--rate") options.telemetryRate = readInteger(argv, ++index, argument);
    else if (argument === "--vehicle") options.vehicle = readValue(argv, ++index, argument);
    else if (argument === "--track") options.track = readValue(argv, ++index, argument);
    else if (argument === "--no-configure") options.configure = false;
    else throw new Error(`未知参数：${argument}`);
  }

  if (options.port < 1 || options.port > 65535) throw new Error("UDP 端口必须在 1..65535。");
  if (options.durationSeconds < 0) throw new Error("持续时间不能为负数。");
  if (options.telemetryRate < 1 || options.telemetryRate > 240) {
    throw new Error("遥测频率必须在 1..240 Hz。");
  }
  return options;
}

async function captureSurvey(options) {
  if (options.configure) {
    const configuration = configureWrcgTelemetry({ telemetryRate: options.telemetryRate });
    console.log(`[WRCG] ${configuration.message}`);
    if (configuration.status === "updated") console.log(`[WRCG] 配置备份：${configuration.backupPath}`);
    if (configuration.status === "game-running") {
      throw new Error("WRCG 正在运行，无法切换到普查采样率。请退出游戏后重新运行。");
    }
  }

  const directory = prepareOutputDirectory(options.outputDirectory);
  const createdAt = Date.now();
  const packetsPath = path.join(directory, "packets.jsonl");
  const markersPath = path.join(directory, "markers.jsonl");
  const packetsWriter = createLineWriter(packetsPath, {
    format: FORMAT,
    version: VERSION,
    createdAt: new Date(createdAt).toISOString(),
    vehicle: options.vehicle,
    track: options.track || null,
    udpPort: options.port,
    configuredTelemetryRateHz: options.configure ? options.telemetryRate : null,
    note: "Every UDP datagram is stored in arrival order. No sampling or interpolation."
  });
  const markersWriter = createLineWriter(markersPath);

  const socket = dgram.createSocket("udp4");
  try {
    await bindSocket(socket, options.port);
  } catch (error) {
    await Promise.all([packetsWriter.close(), markersWriter.close()]);
    throw error;
  }
  socket.setRecvBufferSize(4 * 1024 * 1024);

  console.log("");
  console.log("WRCG 遥测字段普查已开始");
  console.log(`  监听：0.0.0.0:${options.port}`);
  console.log(`  车辆：${options.vehicle}`);
  console.log(`  线路：${options.track || "未填写"}`);
  console.log(`  输出：${directory}`);
  console.log("  建议使用功能完整的 Rally1 混动赛车，完整跑一个赛段。");
  console.log("  驾驶时可切回控制台按 Enter 后输入标记：b=混动放电  r=回收充电  t=涡轮介入  s=换挡  n=文字说明");
  console.log("  单独按 Enter 或 q 结束并生成报告。");
  console.log("");

  const uniqueSizes = new Set();
  let packetCount = 0;
  let totalBytes = 0;
  let firstPacketAt = null;
  let lastPacketAt = null;
  let intervalPackets = 0;
  let lastIntervalAt = Date.now();
  let finishing = false;
  let finishResolve;
  let finishReject;
  let autoStopTimer = null;
  let progressTimer = null;

  const finished = new Promise((resolve, reject) => {
    finishResolve = resolve;
    finishReject = reject;
  });

  async function finish() {
    if (finishing) return;
    finishing = true;
    clearInterval(progressTimer);
    clearTimeout(autoStopTimer);
    rl.close();
    try {
      socket.close();
    } catch {
      // Socket might already be closed by a bind/runtime error.
    }
    try {
      await Promise.all([packetsWriter.close(), markersWriter.close()]);
      finishResolve({
        directory,
        packetsPath,
        packetCount,
        totalBytes,
        startedAt: firstPacketAt,
        endedAt: lastPacketAt
      });
    } catch (error) {
      finishReject(error);
    }
  }

  function mark(name, note = "") {
    const now = Date.now();
    markersWriter.write({
      t: now,
      elapsedMs: firstPacketAt === null ? null : now - firstPacketAt,
      name,
      note
    });
    console.log(`[标记] ${name}${note ? ` - ${note}` : ""}`);
  }

  const rl = readline.createInterface({ input: process.stdin });
  rl.on("line", (line) => {
    const text = line.trim();
    const lowered = text.toLowerCase();
    if (!text || lowered === "q" || lowered === "quit") {
      void finish();
    } else if (lowered === "b") mark("hybrid_boost");
    else if (lowered === "r") mark("hybrid_regen");
    else if (lowered === "t") mark("turbo_on");
    else if (lowered === "s") mark("shift");
    else if (lowered.startsWith("n ")) mark("note", text.slice(2).trim());
    else console.log("可用标记：b、r、t、s、n 文字说明；Enter/q 结束。");
  });

  const signalHandler = () => void finish();
  process.on("SIGINT", signalHandler);
  process.on("SIGTERM", signalHandler);

  socket.on("message", (buffer) => {
    const now = Date.now();
    if (firstPacketAt === null) {
      firstPacketAt = now;
      if (options.durationSeconds > 0) {
        autoStopTimer = setTimeout(() => {
          console.log(`\n已达到设置的单次抓取时长 ${options.durationSeconds} 秒，正在结束。`);
          void finish();
        }, options.durationSeconds * 1000);
      }
    }
    lastPacketAt = now;
    packetCount += 1;
    intervalPackets += 1;
    totalBytes += buffer.length;
    uniqueSizes.add(buffer.length);
    packetsWriter.write({
      seq: packetCount,
      t: now,
      elapsedMs: now - firstPacketAt,
      size: buffer.length,
      data: buffer.toString("base64")
    });
  });
  socket.on("error", (error) => {
    console.error(`[抓取] UDP 错误：${error.message}`);
    if (!finishing) void finish();
  });

  progressTimer = setInterval(() => {
    const now = Date.now();
    const seconds = Math.max(0.001, (now - lastIntervalAt) / 1000);
    const observedRate = intervalPackets / seconds;
    const elapsed = firstPacketAt === null ? 0 : (now - firstPacketAt) / 1000;
    console.log(
      `[抓取] 包数=${packetCount} 当前=${formatNumber(observedRate)}Hz `
      + `时长=${formatNumber(elapsed)}s 大小=${[...uniqueSizes].sort((a, b) => a - b).join(",") || "-"}`
    );
    intervalPackets = 0;
    lastIntervalAt = now;
  }, 2000);
  progressTimer.unref?.();

  try {
    return await finished;
  } finally {
    process.off("SIGINT", signalHandler);
    process.off("SIGTERM", signalHandler);
  }
}

function bindSocket(socket, port) {
  return new Promise((resolve, reject) => {
    const onError = (error) => {
      socket.off("listening", onListening);
      if (error.code === "EADDRINUSE") {
        reject(new Error(
          `UDP ${port} 已被占用。请先关闭 WRCG 无线仪表盘、桌面 EXE 或其他抓包程序。`
        ));
      } else {
        reject(error);
      }
    };
    const onListening = () => {
      socket.off("error", onError);
      resolve();
    };
    socket.once("error", onError);
    socket.once("listening", onListening);
    socket.bind(port, "0.0.0.0");
  });
}

function prepareOutputDirectory(explicitDirectory) {
  const base = explicitDirectory || path.resolve(
    ".captures",
    `survey-${new Date().toISOString().replace(/[:.]/g, "-")}`
  );
  if (explicitDirectory) {
    if (fs.existsSync(base)) throw new Error(`输出目录已存在：${base}`);
    fs.mkdirSync(base, { recursive: true });
    return base;
  }

  let candidate = base;
  let suffix = 2;
  while (fs.existsSync(candidate)) {
    candidate = `${base}-${suffix}`;
    suffix += 1;
  }
  fs.mkdirSync(candidate, { recursive: true });
  return candidate;
}

function createLineWriter(filePath, firstRecord = null) {
  const stream = fs.createWriteStream(filePath, { flags: "wx", encoding: "utf8" });
  if (firstRecord) stream.write(`${JSON.stringify(firstRecord)}\n`);
  return {
    write(value) {
      if (!stream.write(`${JSON.stringify(value)}\n`)) {
        // Backpressure at 30-60 Hz is negligible, but pause-safe writes avoid data loss.
        stream.once("drain", () => {});
      }
    },
    close() {
      return new Promise((resolve, reject) => {
        stream.once("error", reject);
        stream.end(resolve);
      });
    }
  };
}

function analyzeSurvey(inputPath, outputDirectoryOverride = null) {
  const { packetsPath, markersPath, header, records } = loadSurvey(inputPath);
  const markers = loadJsonLines(markersPath);
  const durationMs = records.length > 1
    ? records[records.length - 1].t - records[0].t
    : 0;
  const observedRateHz = durationMs > 0 ? ((records.length - 1) * 1000) / durationMs : 0;
  const groups = groupBySize(records);
  const analyses = [...groups.entries()]
    .sort((left, right) => right[1].length - left[1].length)
    .map(([size, groupRecords]) => analyzeBufferGroup(size, groupRecords, markers));
  const knownFields = analyses.flatMap((analysis) => analysis.knownFields);
  const candidates = {
    continuous: analyses.flatMap((analysis) => analysis.candidates.continuous).slice(0, 30),
    binary: analyses.flatMap((analysis) => analysis.candidates.binary).slice(0, 30),
    discrete: analyses.flatMap((analysis) => analysis.candidates.discrete).slice(0, 30),
    hybridPower: analyses.flatMap((analysis) => analysis.candidates.hybridPower).slice(0, 15),
    turboPressure: analyses.flatMap((analysis) => analysis.candidates.turboPressure).slice(0, 15)
  };
  const summary = {
    format: header.format || FORMAT,
    createdAt: header.createdAt || null,
    vehicle: header.vehicle || null,
    track: header.track || null,
    packetCount: records.length,
    durationSeconds: round(durationMs / 1000),
    observedRateHz: round(observedRateHz),
    sizes: analyses.map((analysis) => ({
      size: analysis.size,
      packets: analysis.packets,
      recognized: analysis.recognizedPackets
    })),
    markers: summarizeMarkers(markers),
    knownFields,
    candidates
  };

  const outputDirectory = outputDirectoryOverride || path.dirname(packetsPath);
  fs.mkdirSync(outputDirectory, { recursive: true });
  const reportPath = path.join(outputDirectory, "report.md");
  const summaryPath = path.join(outputDirectory, "summary.json");
  fs.writeFileSync(summaryPath, `${JSON.stringify(summary, null, 2)}\n`, "utf8");
  writeFieldCsv(path.join(outputDirectory, "float32.csv"), analyses.flatMap((item) => item.floatRows));
  writeFieldCsv(path.join(outputDirectory, "u32.csv"), analyses.flatMap((item) => item.u32Rows));
  writeFieldCsv(path.join(outputDirectory, "u16.csv"), analyses.flatMap((item) => item.u16Rows));
  writeFieldCsv(path.join(outputDirectory, "u8.csv"), analyses.flatMap((item) => item.u8Rows));
  writeDecodedCsv(path.join(outputDirectory, "decoded.csv"), records);
  fs.writeFileSync(reportPath, buildMarkdownReport(summary, markers), "utf8");

  return { reportPath, summaryPath, packetsPath, summary };
}

function analyzeBufferGroup(size, records, markers) {
  const buffers = records.map((record) => Buffer.from(record.data, "base64"));
  const parsed = records.map((record) => parseDatagram(Buffer.from(record.data, "base64")));
  const frames = parsed.map((item) => item.ok ? item.telemetry : null);
  const targets = {
    throttle: frames.map((frame) => numericOrNaN(frame?.throttle)),
    brake: frames.map((frame) => numericOrNaN(frame?.brake)),
    rpm: frames.map((frame) => numericOrNaN(frame?.rpm)),
    speedKph: frames.map((frame) => numericOrNaN(frame?.speedKph)),
    batteryPercent: frames.map((frame) => numericOrNaN(frame?.batteryPercent)),
    batteryDelta: batteryDeltaSeries(records, frames)
  };
  const rows = {};
  for (const [viewName, view] of Object.entries(VIEWS)) {
    rows[viewName] = analyzeView(buffers, size, viewName, view, targets);
  }

  const knownSet = new Set(KNOWN_FIELDS.map((field) => `${field.view}@${field.offset}`));
  const floatRows = rows.f32.map((row) => ({
    ...row,
    known: knownSet.has(`f32@${row.offset}`)
  }));
  const unknownFloats = floatRows.filter((row) => !row.known);
  const continuous = unknownFloats
    .filter((row) => row.finiteRate >= 0.999 && row.uniqueCount >= 3 && row.spread > 0.000001)
    .map((row) => ({
      ...row,
      score: round(
        row.changeRate * 3
        + Math.abs(row.corrThrottle || 0)
        + Math.abs(row.corrBrake || 0)
        + Math.abs(row.corrRpm || 0)
      )
    }))
    .sort((left, right) => right.score - left.score);
  const binary = [...rows.u8, ...rows.u16, ...rows.u32]
    .filter((row) => row.uniqueCount === 2 && row.min === 0 && row.max === 1 && row.changeRate > 0)
    .sort((left, right) => Math.abs(right.corrThrottle || 0) - Math.abs(left.corrThrottle || 0));
  const discrete = [...rows.u8, ...rows.u32]
    .filter((row) => (
      row.uniqueCount >= 3
      && row.uniqueCount <= 20
      && Number.isInteger(row.min)
      && Number.isInteger(row.max)
      && row.changeRate > 0.001
    ))
    .sort((left, right) => Math.abs(right.corrRpm || 0) - Math.abs(left.corrRpm || 0));
  const hybridPower = unknownFloats
    .filter((row) => row.min >= -500 && row.max <= 500 && row.spread > 0.01)
    .sort((left, right) => Math.abs(right.corrBatteryDelta || 0) - Math.abs(left.corrBatteryDelta || 0));
  const turboPressure = unknownFloats
    .filter((row) => row.min >= -1 && row.max <= 500 && row.spread > 0.01)
    .sort((left, right) => (
      Math.abs(right.corrThrottle || 0) + Math.abs(right.corrRpm || 0)
      - Math.abs(left.corrThrottle || 0) - Math.abs(left.corrRpm || 0)
    ));

  return {
    size,
    packets: records.length,
    recognizedPackets: parsed.filter((item) => item.ok).length,
    floatRows,
    u32Rows: rows.u32,
    u16Rows: rows.u16,
    u8Rows: rows.u8,
    knownFields: size >= 264 ? buildKnownFieldRows(floatRows, frames) : [],
    candidates: {
      continuous,
      binary,
      discrete,
      hybridPower,
      turboPressure
    },
    markerCount: markers.length
  };
}

function analyzeView(buffers, size, viewName, view, targets) {
  const rows = [];
  for (let offset = 0; offset + view.bytes <= size; offset += view.step) {
    const values = buffers.map((buffer) => view.read(buffer, offset));
    const stats = computeStatistics(values);
    rows.push({
      size,
      offset,
      view: viewName,
      ...stats,
      corrThrottle: correlationWithTarget(values, targets.throttle),
      corrBrake: correlationWithTarget(values, targets.brake),
      corrRpm: correlationWithTarget(values, targets.rpm),
      corrSpeed: correlationWithTarget(values, targets.speedKph),
      corrBattery: correlationWithTarget(values, targets.batteryPercent),
      corrBatteryDelta: correlationWithTarget(values, targets.batteryDelta)
    });
  }
  return rows;
}

function buildKnownFieldRows(floatRows, frames) {
  return KNOWN_FIELDS.map((field) => {
    const row = floatRows.find((candidate) => (
      candidate.offset === field.offset && candidate.view === field.view
    ));
    let convertedMin = row?.min ?? null;
    let convertedMax = row?.max ?? null;
    if (Number.isFinite(convertedMin) && (field.offset === 148 || field.offset === 252)) {
      convertedMin *= 10;
      convertedMax *= 10;
    } else if (
      Number.isFinite(convertedMin)
      && field.offset >= 100
      && field.offset <= 112
    ) {
      convertedMin *= 3.6;
      convertedMax *= 3.6;
    }
    return {
      offset: field.offset,
      view: field.view,
      name: field.name,
      unit: field.unit,
      finiteRate: row?.finiteRate ?? 0,
      rawMin: row?.min ?? null,
      rawMax: row?.max ?? null,
      rawMean: row?.mean ?? null,
      convertedMin: round(convertedMin),
      convertedMax: round(convertedMax),
      changeRate: row?.changeRate ?? 0,
      status: classifyKnownField(field, row)
    };
  }).concat(frames.some((frame) => Number.isFinite(frame?.batteryPercent)) ? [{
    offset: "160/164",
    view: "derived",
    name: "KERS 百分比",
    unit: "0..1",
    finiteRate: 1,
    rawMin: null,
    rawMax: null,
    rawMean: null,
    convertedMin: round(minimum(finiteValues(frames.map((frame) => numericOrNaN(frame?.batteryPercent))))),
    convertedMax: round(maximum(finiteValues(frames.map((frame) => numericOrNaN(frame?.batteryPercent))))),
    changeRate: null,
    status: "由 160/164 推算"
  }] : []);
}

function classifyKnownField(field, row) {
  if (!row || row.finiteRate < 0.99) return "数据不完整";
  const min = row.min;
  const max = row.max;
  if (!Number.isFinite(min) || !Number.isFinite(max)) return "无有效数值";
  if (field.name === "赛段进度" && (min < -0.05 || max > 1.05)) return "可疑：不符合 0..1";
  if (["油门", "刹车", "离合"].includes(field.name) && (min < -0.05 || max > 1.05)) {
    return "可疑：超出 0..1";
  }
  if (field.name === "转向" && (min < -1.1 || max > 1.1)) return "可疑：超出转向范围";
  if (field.name === "挡位" && (min < -1.5 || max > 12.5)) return "可疑：超出挡位范围";
  if (field.name === "发动机 RPM" && (min < 0 || max > 1500)) return "可疑：原始 RPM 超范围";
  if (field.name === "最大 RPM" && (min < 50 || max > 1500)) return "可疑：最大 RPM 超范围";
  if (field.name.includes("轮速") && Math.max(Math.abs(min), Math.abs(max)) > 160) {
    return "可疑：轮速超范围";
  }
  if (field.name === "KERS 最大量" && max <= 0) return "车型未提供或本次无电量";
  if (row.changeRate === 0) return "范围符合，本次未变化";
  return "范围符合";
}

function buildMarkdownReport(summary, markers) {
  const lines = [
    "# WRCG 遥测字段普查报告",
    "",
    `- 车辆：${summary.vehicle || "未填写"}`,
    `- 赛段：${summary.track || "未填写"}`,
    `- 数据包：${summary.packetCount}`,
    `- 有效时长：${summary.durationSeconds} 秒`,
    `- 观测频率：${summary.observedRateHz} Hz`,
    `- 包长度：${summary.sizes.map((item) => `${item.size}B × ${item.packets}`).join("，")}`,
    "",
    "> 本报告不会仅凭数值范围或相关性把候选偏移认定为游戏字段。",
    "> “已映射”表示当前解析器已有字段约束；“候选”必须结合驾驶动作和下一轮验证确认。",
    ""
  ];

  lines.push("## 当前解析器映射及范围检查", "");
  if (summary.knownFields.length > 0) {
    lines.push("| 偏移 | 类型 | 字段 | 原始最小 | 原始最大 | 换算后范围 | 变化率 | 检查结果 |");
    lines.push("|---:|---|---|---:|---:|---:|---:|---|");
    for (const field of summary.knownFields) {
      lines.push(
        `| ${field.offset} | ${field.view} | ${field.name} | ${formatNumber(field.rawMin)} | `
        + `${formatNumber(field.rawMax)} | ${formatNumber(field.convertedMin)}..${formatNumber(field.convertedMax)} `
        + `| ${formatPercent(field.changeRate)} | ${field.status} |`
      );
    }
  } else {
    lines.push("没有识别出当前 280 字节解析结构。原始偏移统计仍会保留在 CSV 中。");
  }

  lines.push(
    "",
    "## 已知结论",
    "",
    "- “范围符合”只表示该偏移与当前字段假设不冲突，不代表语义已经完全确认。",
    "- 标记为“可疑”的偏移不能直接用于 UI；应结合下一代解析和驾驶标记重新核对。",
    "- 油门、刹车、转向、离合、挡位、RPM、轮速和 KERS 电量比例已有二进制映射。",
    "- 混动充放电方向目前由 KERS 电量变化推断，并非已确认的原生状态字段。",
    "- 电机功率、原生涡轮压力、涡轮状态目前没有可靠的二进制映射。",
    "- 当前解析器里的涡轮状态/压力是估算值，不能作为游戏原生遥测已经存在的证据。",
    "",
    "## 连续浮点候选",
    "",
    "优先观察范围和油门/RPM 相关性都合理的偏移；仍不能只凭相关性命名。",
    "",
    candidateTable(summary.candidates.continuous, "连续"),
    "",
    "## 混动功率候选",
    "",
    "按“与 KERS 电量变化速度的相关性”排序。放电时正功率、回收时负功率的候选值得重点核对。",
    "",
    candidateTable(summary.candidates.hybridPower, "混动功率"),
    "",
    "## 涡轮压力候选",
    "",
    "按油门与 RPM 相关性排序。确认时需要观察收油后是否出现合理压力下降和泄压延迟。",
    "",
    candidateTable(summary.candidates.turboPressure, "压力"),
    "",
    "## 二进制与离散候选",
    "",
    `${candidateTable(summary.candidates.binary, "二进制")}`,
    "",
    `${candidateTable(summary.candidates.discrete, "离散")}`,
    "",
    "## 驾驶标记",
    ""
  );

  if (markers.length === 0) {
    lines.push("本次没有手动标记。");
  } else {
    lines.push("| 时间 | 标记 | 说明 |", "|---:|---|---|");
    for (const marker of markers) {
      lines.push(
        `| ${formatNumber(marker.elapsedMs === null ? null : marker.elapsedMs / 1000)}s `
        + `| ${marker.name} | ${String(marker.note || "").replace(/\|/g, "\\|")} |`
      );
    }
  }

  lines.push(
    "",
    "## 原始文件",
    "",
    "- `packets.jsonl`：每一个 UDP 包，无采样、无插值",
    "- `decoded.csv`：当前解析器逐包输出",
    "- `float32.csv`：全部 4 字节对齐浮点偏移统计与相关性",
    "- `u32.csv`：全部 32 位无符号整数偏移统计",
    "- `u16.csv`：全部 16 位无符号整数偏移统计",
    "- `u8.csv`：全部单字节偏移统计",
    "- `summary.json`：机器可读汇总",
    ""
  );
  return lines.join("\n");
}

function candidateTable(rows, label) {
  if (!rows || rows.length === 0) return `没有发现${label}候选。`;
  const selected = rows.slice(0, 20);
  const lines = [
    "| 包长 | 偏移 | 视图 | 最小 | 最大 | 唯一值 | 变化率 | 油门相关 | 刹车相关 | RPM 相关 | 电量变化相关 |",
    "|---:|---:|---|---:|---:|---:|---:|---:|---:|---:|---:|"
  ];
  for (const row of selected) {
    lines.push(
      `| ${row.size} | ${row.offset} | ${row.view} | ${formatNumber(row.min)} | ${formatNumber(row.max)} `
      + `| ${row.uniqueCount} | ${formatPercent(row.changeRate)} | ${formatNumber(row.corrThrottle)} `
      + `| ${formatNumber(row.corrBrake)} | ${formatNumber(row.corrRpm)} | ${formatNumber(row.corrBatteryDelta)} |`
    );
  }
  return lines.join("\n");
}

function writeFieldCsv(filePath, rows) {
  const columns = [
    "size", "offset", "view", "finiteRate", "count", "min", "max", "mean", "stdDev",
    "uniqueCount", "uniqueRate", "changeRate", "zeroRate", "spread", "corrThrottle", "corrBrake", "corrRpm",
    "corrSpeed", "corrBattery", "corrBatteryDelta"
  ];
  writeCsv(filePath, columns, rows);
}

function writeDecodedCsv(filePath, records) {
  const columns = [
    "seq", "time", "size", "kind", "source", "speedKph", "rpm", "maxRpm", "gear",
    "throttle", "brake", "clutch", "steering", "stageProgress", "batteryPercent"
  ];
  const rows = records.map((record) => {
    const parsed = parseDatagram(Buffer.from(record.data, "base64"));
    const frame = parsed.ok ? parsed.telemetry : {};
    return {
      seq: record.seq,
      time: new Date(record.t).toISOString(),
      size: record.size,
      kind: parsed.kind || "",
      source: frame.source || "",
      speedKph: frame.speedKph,
      rpm: frame.rpm,
      maxRpm: frame.maxRpm,
      gear: frame.gear,
      throttle: frame.throttle,
      brake: frame.brake,
      clutch: frame.clutch,
      steering: frame.steering,
      stageProgress: frame.stageProgress,
      batteryPercent: frame.batteryPercent
    };
  });
  writeCsv(filePath, columns, rows);
}

function writeCsv(filePath, columns, rows) {
  const lines = [columns.join(",")];
  for (const row of rows) {
    lines.push(columns.map((column) => csvValue(row[column])).join(","));
  }
  fs.writeFileSync(filePath, `${lines.join("\n")}\n`, "utf8");
}

function loadSurvey(inputPath) {
  const resolved = path.resolve(inputPath);
  const packetsPath = fs.existsSync(resolved) && fs.statSync(resolved).isDirectory()
    ? path.join(resolved, "packets.jsonl")
    : resolved;
  if (!fs.existsSync(packetsPath)) throw new Error(`找不到抓取文件：${packetsPath}`);
  const lines = fs.readFileSync(packetsPath, "utf8").trim().split(/\r?\n/).filter(Boolean);
  const header = JSON.parse(lines.shift());
  const records = lines
    .map((line, index) => {
      const record = JSON.parse(line);
      return {
        ...record,
        seq: Number.isFinite(Number(record.seq)) ? Number(record.seq) : index + 1
      };
    })
    .sort((left, right) => left.seq - right.seq);
  return {
    packetsPath,
    markersPath: path.join(path.dirname(packetsPath), "markers.jsonl"),
    header,
    records
  };
}

function loadJsonLines(filePath) {
  if (!fs.existsSync(filePath)) return [];
  return fs.readFileSync(filePath, "utf8")
    .split(/\r?\n/)
    .filter(Boolean)
    .map((line) => JSON.parse(line));
}

function groupBySize(records) {
  const groups = new Map();
  for (const record of records) {
    if (!groups.has(record.size)) groups.set(record.size, []);
    groups.get(record.size).push(record);
  }
  return groups;
}

function batteryDeltaSeries(records, frames) {
  const output = new Array(records.length).fill(NaN);
  for (let index = 1; index < records.length; index += 1) {
    const current = frames[index]?.batteryPercent;
    const previous = frames[index - 1]?.batteryPercent;
    const seconds = (records[index].t - records[index - 1].t) / 1000;
    if (Number.isFinite(current) && Number.isFinite(previous) && seconds > 0) {
      output[index] = (current - previous) / seconds;
    }
  }
  return output;
}

function computeStatistics(values) {
  const finite = values.filter(Number.isFinite);
  const unique = new Set(finite.map((value) => Number(value.toPrecision(7))));
  const count = finite.length;
  const sum = finite.reduce((total, value) => total + value, 0);
  const mean = count > 0 ? sum / count : NaN;
  const variance = count > 0
    ? finite.reduce((total, value) => total + (value - mean) ** 2, 0) / count
    : NaN;
  let changes = 0;
  let transitions = 0;
  for (let index = 1; index < values.length; index += 1) {
    if (Number.isFinite(values[index - 1]) && Number.isFinite(values[index])) {
      transitions += 1;
      if (values[index] !== values[index - 1]) changes += 1;
    }
  }
  return {
    finiteRate: values.length > 0 ? round(count / values.length) : 0,
    count,
    min: count > 0 ? minimum(finite) : null,
    max: count > 0 ? maximum(finite) : null,
    mean: count > 0 ? round(mean) : null,
    stdDev: count > 0 ? round(Math.sqrt(variance)) : null,
    uniqueCount: unique.size,
    uniqueRate: count > 0 ? round(unique.size / count) : 0,
    changeRate: transitions > 0 ? round(changes / transitions) : 0,
    zeroRate: count > 0 ? round(finite.filter((value) => value === 0).length / count) : 0,
    spread: count > 0 ? maximum(finite) - minimum(finite) : 0
  };
}

function correlationWithTarget(values, target) {
  const left = [];
  const right = [];
  for (let index = 0; index < values.length; index += 1) {
    if (Number.isFinite(values[index]) && Number.isFinite(target[index])) {
      left.push(values[index]);
      right.push(target[index]);
    }
  }
  return pearsonCorrelation(left, right);
}

function pearsonCorrelation(left, right) {
  if (left.length !== right.length || left.length < 3) return null;
  const leftMean = left.reduce((sum, value) => sum + value, 0) / left.length;
  const rightMean = right.reduce((sum, value) => sum + value, 0) / right.length;
  let numerator = 0;
  let leftSquares = 0;
  let rightSquares = 0;
  for (let index = 0; index < left.length; index += 1) {
    const leftDelta = left[index] - leftMean;
    const rightDelta = right[index] - rightMean;
    numerator += leftDelta * rightDelta;
    leftSquares += leftDelta ** 2;
    rightSquares += rightDelta ** 2;
  }
  const denominator = Math.sqrt(leftSquares * rightSquares);
  return denominator > 0 ? round(numerator / denominator) : null;
}

function summarizeMarkers(markers) {
  const counts = {};
  for (const marker of markers) counts[marker.name] = (counts[marker.name] || 0) + 1;
  return { total: markers.length, counts };
}

function safeFloat(read) {
  try {
    return read();
  } catch {
    return NaN;
  }
}

function safeNumber(read) {
  try {
    const value = read();
    return Number.isFinite(value) ? value : NaN;
  } catch {
    return NaN;
  }
}

function numericOrNaN(value) {
  const number = Number(value);
  return Number.isFinite(number) ? number : NaN;
}

function minimum(values) {
  return values.length ? Math.min(...values) : null;
}

function maximum(values) {
  return values.length ? Math.max(...values) : null;
}

function finiteValues(values) {
  return values.filter(Number.isFinite);
}

function round(value) {
  if (!Number.isFinite(value)) return null;
  if (Math.abs(value) >= 100000) return Math.round(value);
  return Number(value.toFixed(6));
}

function csvValue(value) {
  if (value === null || value === undefined) return "";
  const text = String(value);
  return /[",\r\n]/.test(text) ? `"${text.replace(/"/g, "\"\"")}"` : text;
}

function formatNumber(value) {
  if (value === null || value === undefined || !Number.isFinite(Number(value))) return "-";
  const number = Number(value);
  if (Math.abs(number) >= 1000) return number.toFixed(1);
  return Number(number.toFixed(4)).toString();
}

function formatPercent(value) {
  if (value === null || value === undefined || !Number.isFinite(Number(value))) return "-";
  return `${(Number(value) * 100).toFixed(1)}%`;
}

function readValue(argv, index, flag) {
  if (index >= argv.length) throw new Error(`${flag} 缺少参数。`);
  return argv[index];
}

function readInteger(argv, index, flag) {
  const value = Number(readValue(argv, index, flag));
  if (!Number.isInteger(value)) throw new Error(`${flag} 必须是整数。`);
  return value;
}

function printHelp() {
  console.log([
    "WRCG 遥测字段普查",
    "",
    "抓取：",
    "  node tools/wrcg-field-survey.js [选项]",
    "",
    "选项：",
    "  --port <端口>         UDP 监听端口，默认 20777",
    "  --rate <Hz>           自动写入游戏的遥测频率，默认 60",
    "  --duration <秒>       从收到第一个包开始计时，自动结束",
    "  --output <目录>       指定输出目录",
    "  --vehicle <名称>      写入报告，默认 Rally1 Hybrid",
    "  --track <名称>        写入报告",
    "  --no-configure        不修改 WRCG 遥测配置",
    "",
    "停止后自动生成 report.md、summary.json 和多个 CSV。",
    "",
    "重新分析：",
    "  node tools/wrcg-field-survey.js analyze .captures/survey-xxxx",
    "  node tools/wrcg-field-survey.js analyze old.packets.jsonl --output .captures/reanalysis"
  ].join("\n"));
}

if (require.main === module) {
  main().catch((error) => {
    console.error(error.message);
    process.exitCode = 1;
  });
}

module.exports = {
  analyzeBufferGroup,
  analyzeSurvey,
  buildMarkdownReport,
  classifyKnownField,
  computeStatistics,
  loadSurvey,
  parseArguments,
  pearsonCorrelation,
  summarizeMarkers
};
