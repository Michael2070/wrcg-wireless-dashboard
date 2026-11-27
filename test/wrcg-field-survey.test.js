"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const {
  analyzeSurvey,
  classifyKnownField,
  computeStatistics,
  pearsonCorrelation
} = require("../tools/wrcg-field-survey");

test("field statistics report transitions instead of only unique values", () => {
  const stats = computeStatistics([0, 0, 0, 1, 1, 1, 1, 1]);
  assert.equal(stats.count, 8);
  assert.equal(stats.uniqueCount, 2);
  assert.equal(stats.changeRate, Number((1 / 7).toFixed(6)));
  assert.equal(stats.min, 0);
  assert.equal(stats.max, 1);
});

test("Pearson correlation detects proportional candidate signals", () => {
  assert.equal(pearsonCorrelation([1, 2, 3, 4], [2, 4, 6, 8]), 1);
  assert.equal(pearsonCorrelation([1, 2, 3], [3, 2, 1]), -1);
  assert.equal(pearsonCorrelation([1, 1, 1], [1, 2, 3]), null);
});

test("known mappings are rejected when their observed range is implausible", () => {
  assert.equal(
    classifyKnownField(
      { name: "赛段进度" },
      { finiteRate: 1, min: 3.3, max: 3.4, changeRate: 0 }
    ),
    "可疑：不符合 0..1"
  );
  assert.equal(
    classifyKnownField(
      { name: "油门" },
      { finiteRate: 1, min: 0, max: 1, changeRate: 0.5 }
    ),
    "范围符合"
  );
});

test("survey analysis writes a report and recognizes WRCG 280 telemetry", (t) => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), "wrcg-field-survey-"));
  t.after(() => fs.rmSync(directory, { recursive: true, force: true }));
  const packetsPath = path.join(directory, "packets.jsonl");
  const records = [];

  const header = {
    format: "wrcg-dashboard-field-survey",
    version: 1,
    createdAt: new Date(0).toISOString(),
    vehicle: "Rally1 Hybrid",
    track: "Synthetic test"
  };
  const lines = [JSON.stringify(header)];
  for (let index = 0; index < 30; index += 1) {
    const packet = Buffer.alloc(280);
    packet.writeFloatLE(index / 29, 12);
    for (const offset of [100, 104, 108, 112]) packet.writeFloatLE(10 + index * 0.1, offset);
    packet.writeFloatLE(index / 29, 116);
    packet.writeFloatLE(0, 120);
    packet.writeFloatLE(1 - index / 29, 124);
    packet.writeFloatLE(0.1, 128);
    packet.writeFloatLE(index < 15 ? 3 : 4, 132);
    packet.writeFloatLE(300 + index * 2, 148);
    packet.writeFloatLE(0.9 - index * 0.01, 160);
    packet.writeFloatLE(1, 164);
    packet.writeFloatLE(800, 252);
    packet.writeFloatLE(index * 2, 180);
    packet.writeUInt32LE(index >= 15 ? 1 : 0, 184);
    const timestamp = 1_700_000_000_000 + index * 33;
    records.push({ seq: index + 1, t: timestamp, elapsedMs: index * 33, size: 280 });
    lines.push(JSON.stringify({
      ...records[records.length - 1],
      data: packet.toString("base64")
    }));
  }
  fs.writeFileSync(packetsPath, `${lines.join("\n")}\n`, "utf8");
  fs.writeFileSync(path.join(directory, "markers.jsonl"), `${JSON.stringify({
    t: 1_700_000_000_500,
    elapsedMs: 500,
    name: "hybrid_boost",
    note: "test"
  })}\n`, "utf8");

  const result = analyzeSurvey(directory);
  assert.equal(result.summary.packetCount, 30);
  assert.equal(result.summary.sizes[0].size, 280);
  assert.equal(result.summary.sizes[0].recognized, 30);
  assert.equal(result.summary.markers.total, 1);
  assert.ok(result.summary.knownFields.some((field) => field.name === "油门"));
  assert.ok(result.summary.candidates.continuous.some((field) => field.offset === 180));
  assert.ok(fs.existsSync(result.reportPath));
  assert.ok(fs.existsSync(path.join(directory, "float32.csv")));
  assert.ok(fs.existsSync(path.join(directory, "decoded.csv")));
});
