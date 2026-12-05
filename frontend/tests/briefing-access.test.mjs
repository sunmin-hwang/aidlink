import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { setImmediate } from "node:timers/promises";
import { test } from "node:test";
import { URL } from "node:url";
import ts from "typescript";
import * as briefingDisplay from "../src/lib/briefing-display.ts";

const require = createRequire(import.meta.url);
const source = readFileSync(new URL("../src/app/briefings/page.tsx", import.meta.url), "utf8");
const compiled = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, esModuleInterop: true, target: ts.ScriptTarget.ES2022 },
}).outputText;
const reportId = "205f5555-d856-4c40-86ff-f8e7078f4fff";

class ApiError extends Error {
  constructor(status) {
    super("request failed");
    this.status = status;
  }
}

async function loadPage(status) {
  const states = [];
  const refs = [];
  let stateIndex = 0;
  let refIndex = 0;
  let effect;
  let requests = 0;
  let tick;
  const module = { exports: {} };
  const react = {
    useState(initial) {
      const index = stateIndex++;
      if (!(index in states)) states[index] = initial;
      return [states[index], value => { states[index] = value; }];
    },
    useRef(initial) { return refs[refIndex++] ??= { current: initial }; },
    useCallback(fn) { return fn; },
    useEffect(fn) { effect ??= fn; },
  };
  const imports = name => {
    if (name === "react") return react;
    if (name === "next/link") return { __esModule: true, default: "a" };
    if (name.endsWith("/api")) return { ApiError, apiFetch: async path => {
      requests++;
      if (path.endsWith("/briefing-access")) return { enabled: true, subscribed: false, trialUsed: true };
      if (path.endsWith("/briefings")) return [{ id: reportId }];
      throw new ApiError(status);
    } };
    if (name.endsWith("briefing-display")) return briefingDisplay;
    if (name.endsWith(".css") || name.includes("/components/")) return {};
    return require(name);
  };
  const window = { location: { search: `?report=${reportId}` }, history: { replaceState() {} }, addEventListener() {} };
  new Function("require", "module", "exports", "window", "setInterval", compiled)(
    imports, module, module.exports, window, fn => { tick = fn; },
  );
  module.exports.default();
  effect();
  await setImmediate();
  tick();
  assert.equal(requests, 3, "expired or forbidden access does not keep polling");
  stateIndex = 0;
  refIndex = 0;
  return JSON.stringify(module.exports.default());
}

test("an expired briefing session offers login with the selected report as the return path", async () => {
  const view = await loadPage(401);
  assert.match(view, /로그인이 만료되었습니다/);
  assert.match(view, new RegExp(`"next":"/briefings\\?report=${reportId}"`));
  assert.doesNotMatch(view, /브리핑을 이용할 수 없습니다/);
});

test("forbidden briefing access offers policy search without suggesting login", async () => {
  const view = await loadPage(403);
  assert.match(view, /브리핑을 이용할 수 없습니다/);
  assert.match(view, /무료 정책 검색/);
  assert.doesNotMatch(view, /다시 로그인/);
});
