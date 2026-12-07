import assert from "node:assert/strict";
import { test } from "node:test";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { URL } from "node:url";
import { setImmediate } from "node:timers/promises";
import ts from "typescript";
const require = createRequire(import.meta.url);
const code = ts.transpileModule(readFileSync(new URL("../src/app/simulation/page.tsx", import.meta.url), "utf8"), {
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
    if (name.endsWith("policy-display")) return require("../src/lib/policy-display.ts");
    if (name.endsWith("pagination")) return { paginationItems: () => [1, 2, 3] };
    if (name.endsWith("FeedbackState")) return { FeedbackState: "feedback" };
    if (name.endsWith("SimulationCard")) return { SimulationCard: "simulation-card" };
    if (name.endsWith("simulation-input")) return require("../src/lib/simulation-input.ts");
    if (name.endsWith("simulation-history")) return require("../src/lib/simulation-history.ts");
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


const submit = async (h) => { nodes(h.render(), node => node.type === "form")[0].props.onSubmit({ preventDefault() {} }); await setImmediate(); };
const cards = (h) => nodes(h.render(), node => node.type === "simulation-card");

test("profile preview shows changed input values from the simulation request", async () => {
  const h = harness([profile, result()]);
  h.start();
  await setImmediate();
  const rows = nodes(h.render(), node => node.type === "tbody")[0].props.children;
  const income = rows.find(row => row.key === "personalMonthlyIncome");
  assert.deepEqual(income.props.children.map(cell => cell.props.children), ["월 개인소득", "0원", "2,500,000원"]);
  assert.equal(rows.some(row => row.key === "regionCode"), false);
  await submit(h);
  assert.equal(JSON.parse(h.calls.at(-1)[1].body).changes.personalMonthlyIncome, 2500000);
});

test("moving regions does not force a housing or household change", async () => {
  const h = harness([{ ...profile, housingType: "WITH_PARENTS", householdType: "WITH_PARENTS" }, result(), result()]);
  h.start();
  await setImmediate();
  select(h, "상황 변화").props.onChange({ target: { value: "INDEPENDENCE" } });
  select(h, "변경 후 거주지역").props.onChange({ target: { value: "BUSAN" } });
  assert.equal(select(h, "변경 후 주거 형태").props.value, "");
  assert.equal(select(h, "변경 후 가구 형태").props.value, "");
  await submit(h);
  assert.deepEqual(JSON.parse(h.calls.at(-1)[1].body).changes, { regionCode: "BUSAN" });

  select(h, "변경 후 가구 형태").props.onChange({ target: { value: "SINGLE" } });
  await submit(h);
  assert.deepEqual(JSON.parse(h.calls.at(-1)[1].body).changes, { regionCode: "BUSAN", householdType: "SINGLE" });
});

test("marriage and birth submit only the fields set in the current form", async () => {
  const current = { ...profile, maritalStatus: "SINGLE", householdType: "WITH_CHILDREN", householdSize: 3, childrenCount: 1 };
  const h = harness([current, result(), result(), result()]);
  h.start();
  await setImmediate();
  select(h, "상황 변화").props.onChange({ target: { value: "MARRIAGE" } });
  select(h, "변경 후 가구 형태").props.onChange({ target: { value: "COUPLE" } });
  await submit(h);
  assert.deepEqual(JSON.parse(h.calls.at(-1)[1].body).changes, { householdType: "COUPLE" });

  nodes(h.render(), node => node.type === "input")[0].props.onChange({ target: { value: "4" } });
  await submit(h);
  assert.deepEqual(JSON.parse(h.calls.at(-1)[1].body).changes, { householdType: "COUPLE", householdSize: 4 });

  select(h, "상황 변화").props.onChange({ target: { value: "CHILDBIRTH" } });
  nodes(h.render(), node => node.type === "input")[0].props.onChange({ target: { value: "2" } });
  await submit(h);
  assert.deepEqual(JSON.parse(h.calls.at(-1)[1].body), { currentProfile: current, changes: { childrenCount: 2 } });
});

test("failed profile lookup blocks comparison even with a stale local profile", async () => {
  const h = harness([new ApiError(503), profile], { regionCode: "BUSAN" }); h.start(); await setImmediate();
  assert.equal(button(h, "변경 전후 비교").props.disabled, true);
  assert.equal(h.calls.length, 1);
  button(h, "프로필 다시 불러오기").props.onClick(); await setImmediate();
  assert.equal(button(h, "변경 전후 비교").props.disabled, false);
});
test("an empty account profile blocks simulation even if there is old browser profile data", async () => {
  const h = harness([{ regionCode: null }], { regionCode: "BUSAN" }); h.start(); await setImmediate();
  assert.equal(button(h, "변경 전후 비교").props.disabled, true);
  assert.equal(h.calls.length, 1);
});
test("a failed result page hides old cards and retries the identical filters and body", async () => {
  const h = harness([profile, result(), result(), new ApiError(503), result(1)]); h.start(); await setImmediate(); await submit(h);
  select(h, "변화 상태").props.onChange({ target: { value: "NEWLY_ELIGIBLE" } }); await setImmediate();
  await pageButton(h, 2).props.onClick();
  assert.equal(cards(h).length, 0);
  const failed = h.calls.at(-1);
  button(h, "같은 조건으로 다시 비교").props.onClick(); await setImmediate();
  assert.deepEqual(h.calls.at(-1), failed);
  assert.equal(cards(h).length, 1);
});
test("rapid comparisons are deduplicated and pending inputs cannot invalidate their request", async () => {
  let release; const waiting = new Promise(resolve => { release = resolve; });
  const h = harness([profile, waiting]); h.start(); await setImmediate();
  await submit(h); await submit(h);
  assert.equal(h.calls.length, 2);
  assert.equal(nodes(h.render(), node => node.type === "fieldset")[0].props.disabled, true);
  select(h, "상황 변화").props.onChange({ target: { value: "MARRIAGE" } });
  assert.equal(select(h, "상황 변화").props.value, "EMPLOYMENT");
  release(result()); await setImmediate();
  assert.equal(cards(h).length, 1);
});
test("editing the scenario clears old results and resets result filters", async () => {
  const h = harness([profile, result(), result()]); h.start(); await setImmediate(); await submit(h);
  select(h, "변화 상태").props.onChange({ target: { value: "NEWLY_ELIGIBLE" } }); await setImmediate();
  select(h, "상황 변화").props.onChange({ target: { value: "MARRIAGE" } });
  assert.equal(cards(h).length, 0);
  assert.equal(select(h, "상황 변화").props.value, "MARRIAGE");
  assert.equal(button(h, "변경 전후 비교").props.disabled, false);
});
test("session expiration removes stale actions and offers login", async () => {
  const h = harness([profile, result(), new ApiError(401)]); h.start(); await setImmediate(); await submit(h);
  await pageButton(h, 2).props.onClick();
  assert.equal(cards(h).length, 0);
  assert.equal(button(h, "다시 비교").props.disabled, true);
  assert.equal(nodes(h.render(), node => node.props.href === "/auth?next=%2Fsimulation").length, 1);
});
test("empty results can reset filters, and cleanup ignores a late profile response", async () => {
  const h = harness([profile, result(0, 0), result()]); h.start(); await setImmediate(); await submit(h);
  button(h, "필터 초기화").props.onClick(); await setImmediate();
  assert.equal(cards(h).length, 1);
  let release; const late = harness([new Promise(resolve => { release=resolve; })]);
  const cleanup=late.start(); cleanup(); release(profile); await setImmediate();
  assert.equal(button(late, "변경 전후 비교").props.disabled, true);
});
