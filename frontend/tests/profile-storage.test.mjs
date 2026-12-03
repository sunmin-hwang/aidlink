import assert from "node:assert/strict";
import { test } from "node:test";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { URL } from "node:url";
import ts from "typescript";
const require = createRequire(import.meta.url);
const code = ts.transpileModule(readFileSync(new URL("../src/lib/profile-storage.ts", import.meta.url), "utf8"), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
}).outputText;
function storageModule(storage, profile = { regionCode: "SEOUL" }) {
  const module = { exports: {} };
  new Function("require", "module", "exports", "window", code)((name) => name === "./api" ? { apiFetch: async () => profile } : require(name), module, module.exports, { localStorage: storage });
  return module.exports;
}
test("blocked browser storage does not throw and server profiles still load", async () => {
  const api = storageModule({ getItem() { throw new Error("blocked"); }, setItem() { throw new Error("blocked"); } });
  assert.equal(api.loadProfile(), null);
  assert.equal(api.saveProfile({ regionCode: "SEOUL" }), false);
  assert.deepEqual(await api.loadEffectiveProfile(), { regionCode: "SEOUL" });
});
test("cache write failure never replaces a successful server profile with older browser data", async () => {
  const api = storageModule({ getItem: () => JSON.stringify({ regionCode: "BUSAN" }), setItem() { throw new Error("quota"); } });
  assert.deepEqual(await api.loadEffectiveProfile(), { regionCode: "SEOUL" });
});
test("normal browser cache preserves zero values and malformed JSON is recoverable", () => {
  let value = "broken";
  const api = storageModule({ getItem: () => value, setItem(_key, next) { value = next; } });
  assert.equal(api.loadProfile(), null);
  assert.equal(api.saveProfile({ personalMonthlyIncome: 0 }), true);
  assert.deepEqual(api.loadProfile(), { personalMonthlyIncome: 0 });
});
