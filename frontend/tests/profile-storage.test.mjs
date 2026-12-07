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
function storageModule(storage) {
  const module = { exports: {} };
  new Function("require", "module", "exports", "window", code)(require, module, module.exports, { localStorage: storage });
  return module.exports;
}
test("blocked guest browser storage does not throw", () => {
  const api = storageModule({ getItem() { throw new Error("blocked"); }, setItem() { throw new Error("blocked"); } });
  assert.equal(api.loadGuestProfile(), null);
  assert.equal(api.saveGuestProfile({ regionCode: "SEOUL" }), false);
});
test("the guest draft never reads the legacy cache containing account profiles", () => {
  const values = new Map([["aidlink.profile.v1", JSON.stringify({ regionCode: "BUSAN" })]]);
  const api = storageModule({ getItem: (key) => values.get(key) });
  assert.equal(api.loadGuestProfile(), null);
});
test("the guest draft preserves zero values and ignores malformed JSON", () => {
  let value = "broken";
  const api = storageModule({ getItem: () => value, setItem(_key, next) { value = next; } });
  assert.equal(api.loadGuestProfile(), null);
  assert.equal(api.saveGuestProfile({ personalMonthlyIncome: 0 }), true);
  assert.deepEqual(api.loadGuestProfile(), { personalMonthlyIncome: 0 });
});
