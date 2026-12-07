import assert from "node:assert/strict";
import { test } from "node:test";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { URL } from "node:url";
import { setImmediate } from "node:timers/promises";
import ts from "typescript";
const require = createRequire(import.meta.url);
const code = ts.transpileModule(readFileSync(new URL("../src/app/analysis/page.tsx", import.meta.url), "utf8"), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
}).outputText;
class ApiError extends Error { constructor(status) { super("request failed"); this.status = status; } }
const profile = { regionCode: "SEOUL", personalMonthlyIncome: 0 };
const result = (page = 0, total = 41) => ({ content: total ? [{ policyId: 7, eligibilityStatus: "UNKNOWN" }] : [], categories: ["주거"], summary: { UNKNOWN: total }, page, totalElements: total, totalPages: Math.ceil(total / 20), first: page === 0, last: page >= Math.ceil(total / 20) - 1 });

// Production handlers are executed with a small hook store. Actual React/DOM,
// keyboard focus and responsive behavior are verified in the running app.
function harness(responses, stored = null) {
  const state = [], refs = [], calls = [];
  let cursor = 0, refCursor = 0, effect, focused = 0;
  const react = {
    useState(initial) { const i = cursor++; if (!(i in state)) state[i] = initial; return [state[i], (value) => { state[i] = typeof value === "function" ? value(state[i]) : value; }]; },
    useRef(initial) { return refs[refCursor++] ??= { current: initial }; },
    useCallback(callback) { return callback; }, useEffect(callback) { effect ??= callback; },
  };
  const module = { exports: {} };
  const imports = (name) => {
    if (name === "react") return react;
    if (name === "next/link") return { __esModule: true, default: "a" };
    if (name.endsWith("api")) return { ApiError, apiFetch: async (url, options) => { calls.push([url, options]); const value = responses.shift(); if (value instanceof Error) throw value; return value; } };
    if (name.endsWith("profile-storage")) return { loadProfile: () => stored, saveProfile: () => true };
    if (name.endsWith("policy-display")) return { eligibilityLabel: (value) => value, REGION_OPTIONS: [{ value: "SEOUL", label: "서울" }] };
    if (name.endsWith("pagination")) return { paginationItems: () => [1, 2, 3] };
    if (name.endsWith("FeedbackState")) return { FeedbackState: "feedback" };
    if (name.endsWith("AnalysisCard")) return { AnalysisCard: "analysis-card" };
    if (name.endsWith("analysis-links")) return require("../src/lib/analysis-links.ts");
    return require(name);
  };
  new Function("require", "module", "exports", "window", code)(imports, module, module.exports, { location: { search: "" }, history: { replaceState() {} } });
  function render() { cursor = 0; refCursor = 0; const tree = module.exports.default(); refs[4].current = { focus() { focused++; } }; return tree; }
  render(); return { render, start: () => effect(), calls, get focused() { return focused; } };
}
function nodes(node, match) {
  if (Array.isArray(node)) return node.flatMap((child) => nodes(child, match));
  if (!node?.props) return [];
  return [...(match(node) ? [node] : []), ...nodes(node.props.children, match)];
}
const button = (h, name) => nodes(h.render(), (node) => node.type === "button" && node.props.children === name)[0];
const select = (h, label) => nodes(h.render(), (node) => node.type === "label" && String(node.props.children[0]).trim() === label)[0].props.children[1];
const pageButton = (h, page) => nodes(h.render(), (node) => node.props["aria-label"] === `${page}페이지로 이동`)[0];

test("profile lookup failure never analyzes a stale browser profile and can be retried", async () => {
  const h = harness([new ApiError(503), profile], { regionCode: "BUSAN" }); h.start(); await setImmediate();
  assert.equal(button(h, "현재 조건 분석").props.disabled, true);
  assert.equal(h.calls.length, 1);
  button(h, "다시 불러오기").props.onClick(); await setImmediate();
  assert.equal(button(h, "현재 조건 분석").props.disabled, false);
});
test("an empty account profile blocks analysis even if there is old browser profile data", async () => {
  const h = harness([{ regionCode: null }], { regionCode: "BUSAN" }); h.start(); await setImmediate();
  assert.equal(button(h, "현재 조건 분석").props.disabled, true);
  assert.equal(h.calls.length, 1);
});
test("failed pagination hides stale cards and retries the same page and filters", async () => {
  const h = harness([profile, result(), result(), new ApiError(503), result(1)]); h.start(); await setImmediate();
  await button(h, "현재 조건 분석").props.onClick();
  select(h, "판정 상태").props.onChange({ target: { value: "NEAR_MISS" } }); await setImmediate();
  await pageButton(h, 2).props.onClick();
  assert.equal(nodes(h.render(), (node) => node.type === "analysis-card").length, 0);
  assert.equal(select(h, "판정 상태").props.value, "NEAR_MISS");
  const failedUrl = h.calls.at(-1)[0];
  button(h, "다시 불러오기").props.onClick(); await setImmediate();
  assert.equal(h.calls.at(-1)[0], failedUrl);
  assert.equal(new URL(failedUrl, "https://aidlink.test").searchParams.get("page"), "1");
});
test("rapid analysis submissions are deduplicated and filter changes wait for completion", async () => {
  let release; const pending = new Promise((resolve) => { release = resolve; });
  const h = harness([profile, result(), pending]); h.start(); await setImmediate(); await button(h, "현재 조건 분석").props.onClick();
  const submit = button(h, "다시 분석").props.onClick; const first = submit(); await submit();
  select(h, "지역").props.onChange({ target: { value: "SEOUL" } });
  assert.equal(select(h, "지역").props.value, "");
  assert.equal(select(h, "지역").props.disabled, true);
  assert.equal(h.calls.filter((call) => call[1]?.method === "POST").length, 2);
  release(result()); await first;
});
test("analysis 401 offers a return destination and removes previous result actions", async () => {
  const h = harness([profile, result(), new ApiError(401)]); h.start(); await setImmediate(); await button(h, "현재 조건 분석").props.onClick(); await pageButton(h, 2).props.onClick();
  const login = nodes(h.render(), (node) => node.type === "a" && node.props.className === "primary-link")[0];
  const destination = new URL(login.props.href, "https://aidlink.test").searchParams.get("next");
  assert.equal(destination, "/analysis?analyzed=1&page=2");
  assert.equal(nodes(h.render(), (node) => node.props["aria-label"] === "맞춤 분석 결과 페이지").length, 0);
  assert.equal(button(h, "다시 분석").props.disabled, true);
});
test("empty results reset filters and keep zero-valued profile data in the request", async () => {
  const h = harness([profile, result(0, 0), result()]); h.start(); await setImmediate(); await button(h, "현재 조건 분석").props.onClick();
  button(h, "필터 초기화").props.onClick(); await setImmediate();
  assert.equal(JSON.parse(h.calls.at(-1)[1].body).profile.personalMonthlyIncome, 0);
  assert.equal(select(h, "정렬").props.value, "recommended");
});
test("successful pagination restores result heading focus and cleanup ignores an old response", async () => {
  const h = harness([profile, result(), result(1)]); h.start(); await setImmediate(); await button(h, "현재 조건 분석").props.onClick(); await pageButton(h, 2).props.onClick();
  assert.equal(h.focused, 1);
  let release; const stale = harness([new Promise((resolve) => { release = resolve; })]); const cleanup = stale.start(); cleanup(); release(profile); await setImmediate();
  assert.equal(button(stale, "현재 조건 분석").props.disabled, true);
});
