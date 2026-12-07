import assert from "node:assert/strict";
import { test } from "node:test";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { URL } from "node:url";
import React from "react";
import { renderToStaticMarkup } from "react-dom/server";
import ts from "typescript";
import * as display from "../src/lib/policy-display.ts";
const require = createRequire(import.meta.url);
const code = ts.transpileModule(readFileSync(new URL("../src/components/SimulationCard.tsx", import.meta.url), "utf8"), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
}).outputText;
const module = { exports: {} };
new Function("require", "module", "exports", code)((name) => name === "next/link" ? { __esModule: true, default: "a" } : name.endsWith("policy-display") ? display : require(name), module, module.exports);
test("comparison cards keep before/after labels, uncertainty and a policy detail link", () => {
  for (const [before,after] of [["NOT_ELIGIBLE","ELIGIBLE"],["ELIGIBLE","NOT_ELIGIBLE"],["UNKNOWN","UNKNOWN"]]) {
    const markup=renderToStaticMarkup(React.createElement(module.exports.SimulationCard,{policy:{policyId:7,policyName:"긴 정책 제목 ".repeat(15),changeStatus:"UNCHANGED_NOT_ELIGIBLE",current:{eligibilityStatus:before},simulated:{eligibilityStatus:after}}}));
    assert.ok(markup.includes("변경 전")); assert.ok(markup.includes("변경 후"));
    assert.ok(markup.includes(display.eligibilityLabel(before))); assert.ok(markup.includes(display.eligibilityLabel(after)));
    assert.match(markup, /href="\/policies\/7"/);
    assert.match(markup, /<h3>/);
  }
});

test("comparison cards explain a new blocker with the input values and policy threshold", () => {
  const before = {
    field: "PERSONAL_INCOME", operator: "LTE", expectedValues: ["2000000"],
    actualValue: "1800000", status: "PASS", description: "월 개인소득 요건",
  };
  const after = { ...before, actualValue: "2500000", status: "FAIL" };
  const markup = renderToStaticMarkup(React.createElement(module.exports.SimulationCard, {
    policy: {
      policyId: 7, policyName: "소득 기준 정책", changeStatus: "LOST_ELIGIBILITY",
      current: { eligibilityStatus: "ELIGIBLE", conditions: [before], blockingConditions: [] },
      simulated: { eligibilityStatus: "NOT_ELIGIBLE", conditions: [after], blockingConditions: [after] },
    },
  }));
  assert.match(markup, /충족 · 월 개인소득 요건.*입력값 1,800,000원 · 기준 2,000,000원 이하/);
  assert.match(markup, /미충족 · 월 개인소득 요건.*입력값 2,500,000원 · 기준 2,000,000원 이하/);
  assert.equal(markup.match(/2,500,000원/g).length, 1);
});

test("a change to an unknown outcome explains the condition to verify", () => {
  const condition = {
    field: "MANUAL_REVIEW", operator: "REQUIRED", expectedValues: [],
    actualValue: null, status: "UNKNOWN", description: "거주기간 증빙",
    message: "거주기간 증빙 서류를 확인해 주세요.",
  };
  const markup = renderToStaticMarkup(React.createElement(module.exports.SimulationCard, {
    policy: {
      policyId: 7, policyName: "거주 지원", changeStatus: "LOST_ELIGIBILITY",
      current: { eligibilityStatus: "ELIGIBLE", conditions: [condition] },
      simulated: { eligibilityStatus: "UNKNOWN", conditions: [condition], blockingConditions: [] },
    },
  }));
  assert.match(markup, /변경 후 자격 확인 필요/);
  assert.match(markup, /추가 확인 필요 · 거주기간 증빙/);
  assert.match(markup, /거주기간 증빙 서류를 확인해 주세요/);
});
