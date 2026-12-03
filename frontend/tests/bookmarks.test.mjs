import assert from "node:assert/strict";
import { test } from "node:test";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { URL } from "node:url";
import { setImmediate } from "node:timers";
import ts from "typescript";

const require = createRequire(import.meta.url);
const compiled = ts.transpileModule(readFileSync(new URL("../src/app/bookmarks/page.tsx", import.meta.url), "utf8"), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
}).outputText;
class ApiError extends Error { constructor(status) { super("request failed"); this.status = status; } }
const saved = (page = 0, count = 13) => ({ content: [{ id: 42, name: "시험 정책" }], page, totalElements: count, totalPages: Math.ceil(count / 12), first: page === 0, last: page === Math.ceil(count / 12) - 1 });

// Exercise the production handlers with a small hook store; browser tests cover
// real effects, DOM focus, pagination and responsive layout in the running app.
function harness(responses) {
  const state = [], refs = [], calls = [];
  let cursor = 0, refCursor = 0, initialEffect, focused = 0;
  const react = {
    useState(initial) { const index = cursor++; if (!(index in state)) state[index] = initial; return [state[index], (value) => { state[index] = typeof value === "function" ? value(state[index]) : value; }]; },
    useRef(initial) { const index = refCursor++; return refs[index] ??= { current: initial }; },
    useCallback(callback) { return callback; },
    useEffect(callback) { initialEffect ??= callback; },
  };
  const module = { exports: {} };
  const imports = (name) => {
    if (name === "react") return react;
    if (name === "../../lib/api") return { ApiError, apiFetch: async (url, options) => { calls.push([url, options?.method ?? "GET"]); const response = responses.shift(); if (response instanceof Error) throw response; return response; } };
    if (name === "next/link") return { __esModule: true, default: "a" };
    if (name.endsWith("pagination")) return { paginationItems: () => [1, 2] };
    if (name.endsWith("PolicySummaryCard")) return { PolicySummaryCard: "policy-card" };
    if (name.endsWith("FeedbackState")) return { FeedbackState: "feedback" };
    return require(name);
  };
  new Function("require", "module", "exports", compiled)(imports, module, module.exports);
  function render() { cursor = 0; refCursor = 0; const tree = module.exports.default(); refs[1].current = { focus() { focused++; } }; return tree; }
  render();
  return { render, start: () => initialEffect(), calls, get focused() { return focused; } };
}
function elements(node, predicate) {
  if (Array.isArray(node)) return node.flatMap((child) => elements(child, predicate));
  if (!node || typeof node !== "object" || !node.props) return [];
  return [...(predicate(node) ? [node] : []), ...elements(node.props.children, predicate), ...elements(node.props.actions, predicate)];
}
const settle = () => new Promise((resolve) => setImmediate(resolve));
const feedback = (tree) => elements(tree, (node) => node.type === "feedback" && node.props.error)[0];
const button = (tree, label) => elements(tree, (node) => node.type === "button" && node.props.children === label)[0];

test("failed removal hides stale cards and retries GET without a misleading login link", async () => {
  const h = harness([saved(), new ApiError(503), saved()]);
  h.start(); await settle();
  const remove = button(h.render(), "저장 해제");
  // A failed DELETE is uncertain: retry must only read the current saved state.
  await remove.props.onClick();
  let tree = h.render();
  assert.equal(feedback(tree).props.title, "저장 해제를 확인하지 못했습니다.");
  assert.equal(elements(tree, (node) => node.type === "policy-card").length, 0);
  assert.equal(elements(tree, (node) => node.type === "a").length, 0);
  button(tree, "다시 불러오기").props.onClick(); await settle();
  assert.deepEqual(h.calls.map((call) => call[1]), ["GET", "DELETE", "GET"]);
  assert.equal(feedback(h.render()), undefined);
  assert.equal(h.focused, 0);
});

test("401 on removal offers login with a return destination and no retry mutation", async () => {
  const h = harness([saved(), new ApiError(401)]);
  h.start(); await settle();
  await button(h.render(), "저장 해제").props.onClick();
  const tree = h.render();
  assert.equal(feedback(tree).props.title, "다시 로그인해 주세요.");
  assert.equal(elements(tree, (node) => node.type === "a")[0].props.href, "/auth?next=/bookmarks");
  assert.equal(button(tree, "다시 불러오기"), undefined);
});

test("successful DELETE followed by failed GET reports a read failure and retry never repeats DELETE", async () => {
  const h = harness([saved(), undefined, new ApiError(503), saved(0, 12)]);
  h.start(); await settle();
  await button(h.render(), "저장 해제").props.onClick();
  const tree = h.render();
  assert.equal(feedback(tree).props.title, "저장한 정책을 불러오지 못했습니다.");
  assert.equal(elements(tree, (node) => node.type === "policy-card").length, 0);
  assert.equal(h.focused, 0);
  button(tree, "다시 불러오기").props.onClick(); await settle();
  assert.deepEqual(h.calls.map((call) => call[1]), ["GET", "DELETE", "GET", "GET"]);
  assert.equal(feedback(h.render()), undefined);
});

test("successful removal accepts server page clamping and restores heading focus", async () => {
  const h = harness([saved(1), undefined, saved(0, 12)]);
  h.start(); await settle();
  await button(h.render(), "저장 해제").props.onClick();
  assert.equal(h.focused, 1);
  assert.equal(feedback(h.render()), undefined);
  assert.equal(elements(h.render(), (node) => node.props["aria-label"] === "저장한 정책 페이지").length, 0);
});
