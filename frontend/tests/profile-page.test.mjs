import assert from "node:assert/strict";
import { test } from "node:test";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { URL } from "node:url";
import { setImmediate } from "node:timers/promises";
import ts from "typescript";
const require = createRequire(import.meta.url);
const code = ts.transpileModule(readFileSync(new URL("../src/app/profile/page.tsx", import.meta.url), "utf8"), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
}).outputText;
class ApiError extends Error { constructor(status) { super("request failed"); this.status = status; } }
const session = { authenticated: true }, profile = { regionCode: "SEOUL", personalMonthlyIncome: null };
// Execute production request/change/submit handlers; the browser separately
// covers React effects, native validation, focus and responsive layout.
function harness(responses, { localWritable = true, stored = { regionCode: "BUSAN" } } = {}) {
  const state = [], refs = [], calls = [], writes = [];
  let cursor = 0, refCursor = 0, effect;
  const react = {
    useState(initial) { const i = cursor++; if (!(i in state)) state[i] = initial; return [state[i], (value) => { state[i] = typeof value === "function" ? value(state[i]) : value; }]; },
    useRef(initial) { return refs[refCursor++] ??= { current: initial }; },
    useCallback(callback) { return callback; }, useEffect(callback) { effect ??= callback; },
  };
  const module = { exports: {} };
  const imports = (name) => {
    if (name === "react") return react;
    if (name === "next/link") return { __esModule: true, default: "a" };
    if (name.endsWith("api")) return { ApiError, apiFetch: async (url, options) => { calls.push([url, options]); const result = responses.shift(); if (result instanceof Error) throw result; return result; } };
    if (name.endsWith("profile-storage")) return { loadGuestProfile: () => stored, saveGuestProfile(value) { writes.push(value); return localWritable; } };
    if (name.endsWith("policy-display")) return new Proxy({}, { get: () => [] });
    if (name.endsWith("FeedbackState")) return { FeedbackState: "feedback" };
    return require(name);
  };
  new Function("require", "module", "exports", code)(imports, module, module.exports);
  function render() { cursor = 0; refCursor = 0; return module.exports.default(); }
  render(); return { render, start: () => effect(), calls, writes };
}
function nodes(node, match) {
  if (Array.isArray(node)) return node.flatMap((child) => nodes(child, match));
  if (!node?.props) return [];
  return [...(match(node) ? [node] : []), ...nodes(node.props.children, match)];
}
const form = (h) => nodes(h.render(), (node) => node.type === "form")[0];
const message = (h, role) => nodes(h.render(), (node) => node.props.role === role)[0];
const event = { preventDefault() {} };

test("an account with an empty server profile never displays or submits a guest profile", async () => {
  const empty = { birthDate: null, regionCode: null, employmentStatus: null };
  const h = harness([session, empty, empty]);
  h.start(); await setImmediate();
  assert.equal(nodes(form(h), (node) => node.type === "select")[0].props.value, "");
  await form(h).props.onSubmit(event);
  assert.deepEqual(JSON.parse(h.calls.at(-1)[1].body), empty);
  assert.equal(h.writes.length, 0);
});
test("failed authenticated load never exposes an empty or browser-only editable form", async () => {
  const h = harness([session, new ApiError(503), session, profile]); h.start(); await setImmediate();
  assert.equal(form(h), undefined);
  const feedback = nodes(h.render(), (node) => node.type === "feedback")[0];
  assert.equal(feedback.props.error, true);
  nodes(feedback, (node) => node.type === "button")[0].props.onClick(); await setImmediate();
  assert.ok(form(h)); assert.equal(h.writes.length, 0);
});
test("failed save keeps the input including zero and never caches unconfirmed data", async () => {
  const h = harness([session, profile, new ApiError(503), { ...profile, personalMonthlyIncome: 0 }]); h.start(); await setImmediate();
  nodes(h.render(), (node) => node.props.className === "details-toggle")[0].props.onClick();
  const input = nodes(h.render(), (node) => node.type === "label" && node.props.children[0] === "월 개인소득(원)")[0].props.children[1];
  input.props.onChange({ target: { value: "0" } });
  await form(h).props.onSubmit(event);
  assert.ok(message(h, "alert")); assert.equal(h.writes.length, 0);
  assert.equal(JSON.parse(h.calls.at(-1)[1].body).personalMonthlyIncome, 0);
  await form(h).props.onSubmit(event);
  assert.equal(h.writes.length, 0); assert.ok(message(h, "status"));
});
test("rapid duplicate saves issue one PUT and disable profile editing while pending", async () => {
  let release; const pending = new Promise((resolve) => { release = resolve; });
  const h = harness([session, profile, pending]); h.start(); await setImmediate();
  const submit = form(h).props.onSubmit; const first = submit(event); await submit(event);
  assert.equal(h.calls.filter((call) => call[1]?.method === "PUT").length, 1);
  assert.equal(nodes(h.render(), (node) => node.props.className === "profile-fields")[0].props.disabled, true);
  release(profile); await first; assert.ok(message(h, "status"));
});
test("401 on save retains the form and offers a profile return path instead of local fallback", async () => {
  const h = harness([session, profile, new ApiError(401)]); h.start(); await setImmediate(); await form(h).props.onSubmit(event);
  assert.ok(message(h, "alert")); assert.equal(h.writes.length, 0);
  assert.equal(nodes(h.render(), (node) => node.props.className === "profile-fields")[0].props.disabled, true);
  assert.ok(nodes(h.render(), (node) => node.type === "a" && node.props.href === "/auth?next=/profile").length);
});
test("server save remains successful when browser cache writes are blocked", async () => {
  const h = harness([session, profile, profile], { localWritable: false }); h.start(); await setImmediate(); await form(h).props.onSubmit(event);
  assert.ok(message(h, "status")); assert.equal(message(h, "alert"), undefined);
});
test("guest browser storage failure is never announced as a successful save", async () => {
  const h = harness([{ authenticated: false }], { localWritable: false }); h.start(); await setImmediate(); await form(h).props.onSubmit(event);
  assert.ok(message(h, "alert")); assert.equal(message(h, "status"), undefined);
  assert.equal(h.calls.length, 1);
});
