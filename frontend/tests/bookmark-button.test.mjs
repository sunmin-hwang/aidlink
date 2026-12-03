import assert from "node:assert/strict";
import { test } from "node:test";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { URL } from "node:url";
import { setImmediate } from "node:timers/promises";
import ts from "typescript";

const require = createRequire(import.meta.url);
const code = ts.transpileModule(readFileSync(new URL("../src/components/BookmarkButton.tsx", import.meta.url), "utf8"), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
}).outputText;
class ApiError extends Error { constructor(status) { super("request failed"); this.status = status; } }

// Execute production handlers in a hook store; real DOM/effect behavior is also
// verified against the running local Docker app.
function harness(responses) {
  const state = [], refs = [], calls = [];
  let cursor = 0, refCursor = 0, effect;
  const react = {
    useState(initial) { const index = cursor++; if (!(index in state)) state[index] = initial; return [state[index], (value) => { state[index] = typeof value === "function" ? value(state[index]) : value; }]; },
    useRef(initial) { return refs[refCursor++] ??= { current: initial }; },
    useCallback(callback) { return callback; },
    useEffect(callback) { effect ??= callback; },
  };
  const module = { exports: {} };
  const imports = (name) => {
    if (name === "react") return react;
    if (name === "next/link") return { __esModule: true, default: "a" };
    if (name === "../lib/api") return { ApiError, apiFetch: async (url, options) => { calls.push([url, options?.method ?? "GET"]); const response = responses.shift(); if (response instanceof Error) throw response; return response; } };
    return require(name);
  };
  new Function("require", "module", "exports", code)(imports, module, module.exports);
  function render() { cursor = 0; refCursor = 0; return module.exports.BookmarkButton({ policyId: 1483 }); }
  render();
  return { render, start: () => effect(), calls };
}
const ready = { authenticated: true };
const unsaved = { bookmarked: false };
const retry = (tree) => tree.props.children.find((node) => node.type === "button");

test("status lookup failure is recoverable and retry reads the actual saved state", async () => {
  const h = harness([ready, new ApiError(503), ready, { bookmarked: true }]);
  h.start(); await setImmediate();
  assert.equal(h.render().props.children[0].props.role, "alert");
  retry(h.render()).props.onClick(); await setImmediate();
  assert.equal(h.render().props["aria-pressed"], true);
  assert.ok(h.calls.every((call) => call[1] === "GET"));
});

test("uncertain mutation never automatically repeats POST when checking saved state", async () => {
  const h = harness([ready, unsaved, new ApiError(503), ready, { bookmarked: true }]);
  h.start(); await setImmediate();
  await h.render().props.onClick();
  assert.equal(h.render().props.children[0].props.role, "alert");
  retry(h.render()).props.onClick(); await setImmediate();
  assert.equal(h.render().props["aria-pressed"], true);
  assert.deepEqual(h.calls.map((call) => call[1]), ["GET", "GET", "POST", "GET", "GET"]);
});

test("401 offers login returning to the same detail page", async () => {
  const h = harness([ready, unsaved, new ApiError(401)]);
  h.start(); await setImmediate(); await h.render().props.onClick();
  assert.equal(h.render().type, "a");
  assert.equal(h.render().props.href, "/auth?next=%2Fpolicies%2F1483");
});

test("rapid duplicate submissions issue one mutation and successful toggle uses DELETE next", async () => {
  let release;
  const pending = new Promise((resolve) => { release = resolve; });
  const h = harness([ready, unsaved, pending, undefined]);
  h.start(); await setImmediate();
  const button = h.render();
  const first = button.props.onClick(); await button.props.onClick();
  assert.equal(h.calls.filter((call) => call[1] === "POST").length, 1);
  assert.equal(h.render().props.disabled, true);
  release(); await first;
  assert.equal(h.render().props["aria-pressed"], true);
  await h.render().props.onClick();
  assert.equal(h.calls.at(-1)[1], "DELETE");
  assert.equal(h.render().props["aria-pressed"], false);
});

test("effect cleanup invalidates an old status response", async () => {
  let release;
  const h = harness([new Promise((resolve) => { release = resolve; })]);
  const cleanup = h.start(); cleanup(); release(ready); await setImmediate();
  assert.equal(h.calls.length, 1);
  assert.equal(h.render().props.disabled, true);
});
