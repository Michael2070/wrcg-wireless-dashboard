"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const THEME_ROOT = path.resolve(__dirname, "../android-app/app/src/main/assets/themes");
const COLOR = /^#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?$/;
const LAYER_TYPES = new Set(["rect", "text", "readout", "status"]);

function readJson(file) {
  return JSON.parse(fs.readFileSync(path.join(THEME_ROOT, file), "utf8"));
}

function assertNormalized(value, name) {
  assert.equal(typeof value, "number", `${name} should be numeric`);
  assert.ok(value >= 0 && value <= 1, `${name} should be normalized`);
}

test("built-in theme catalog is ordered and has stable IDs", () => {
  const catalog = readJson("catalog.json");
  assert.equal(catalog.schemaVersion, 1);
  assert.deepEqual(catalog.themes, ["06-converging.json", "core-gear.json"]);
  const themes = catalog.themes.map(readJson);
  assert.deepEqual(themes.map((theme) => theme.id), ["builtin.06", "builtin.core"]);
  assert.equal(new Set(themes.map((theme) => theme.id)).size, themes.length);
});

test("built-in themes follow the version 1 authoring contract", () => {
  for (const file of readJson("catalog.json").themes) {
    const theme = readJson(file);
    assert.equal(theme.schemaVersion, 1, file);
    assert.match(theme.id, /^[a-z0-9]+(?:[._-][a-z0-9]+)+$/, file);
    assert.ok(theme.name && theme.description, file);
    assert.match(theme.background, COLOR, file);
    assert.ok(theme.layers.length > 0 && theme.layers.length <= 128, file);

    for (const [token, color] of Object.entries(theme.palette)) {
      assert.match(color, COLOR, `${file}: palette.${token}`);
    }

    for (const [index, layer] of theme.layers.entries()) {
      assert.ok(LAYER_TYPES.has(layer.type), `${file}: layer ${index} type`);
      if (layer.type === "rect") {
        assertNormalized(layer.x, `${file}: layer ${index} x`);
        assertNormalized(layer.y, `${file}: layer ${index} y`);
        assertNormalized(layer.width, `${file}: layer ${index} width`);
        assertNormalized(layer.height, `${file}: layer ${index} height`);
        if (layer.activation?.type === "threshold") {
          assert.ok([0, 1, 2].includes(layer.activation.index));
        }
      } else if (layer.type === "text") {
        assertNormalized(layer.x, `${file}: layer ${index} x`);
        assertNormalized(layer.y, `${file}: layer ${index} y`);
        assertNormalized(layer.size, `${file}: layer ${index} size`);
      } else if (layer.type === "readout") {
        assertNormalized(layer.x, `${file}: layer ${index} x`);
        assertNormalized(layer.top, `${file}: layer ${index} top`);
        assertNormalized(layer.bottom, `${file}: layer ${index} bottom`);
        assert.ok(layer.bottom > layer.top, `${file}: layer ${index} range`);
      } else {
        assertNormalized(layer.dotX, `${file}: layer ${index} dotX`);
        assertNormalized(layer.dotY, `${file}: layer ${index} dotY`);
        assertNormalized(layer.dotRadius, `${file}: layer ${index} dotRadius`);
      }
    }
  }
});

test("core theme gates its central redline flash", () => {
  const theme = readJson("core-gear.json");
  const central = theme.layers.find(
    (layer) => layer.type === "rect" && layer.fillActive === "coreActive"
  );
  assert.ok(central);
  assert.equal(central.redlineFlashGated, true);
  assert.equal(central.fillRedline, "redline");
});

test("06 theme lights symmetric columns from the outside inward", () => {
  const theme = readJson("06-converging.json");
  const columns = theme.layers
    .filter((layer) => layer.type === "rect" && layer.activation?.type === "threshold")
    .sort((left, right) => left.x - right.x);
  assert.equal(columns.length, 6);
  assert.deepEqual(
    columns.map((layer) => layer.activation.index),
    [0, 1, 2, 2, 1, 0]
  );
  assert.deepEqual(
    columns.map((layer) => layer.fillActive),
    ["low", "mid", "redline", "redline", "mid", "low"]
  );
});
