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
const code = ts.transpileModule(readFileSync(new URL("../src/components/AnalysisCard.tsx", import.meta.url), "utf8"), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
}).outputText;
const module = { exports: {} };
new Function("require", "module", "exports", code)((name) => name === "next/link" ? { __esModule: true, default: "a" } : name.endsWith("policy-display") ? display : require(name), module, module.exports);
test("all result states retain uncertainty guidance, readable conditions and a separate detail link", () => {
  const conditions = ["PASS", "FAIL", "UNKNOWN"].map((status) => ({ field: status, status, description: `${status} 조건`, message: `${status} 근거` }));
  for (const status of ["ELIGIBLE", "NEAR_MISS", "UNKNOWN", "NOT_ELIGIBLE"]) {
    const markup = renderToStaticMarkup(React.createElement(module.exports.AnalysisCard, { analysis: { policyId: 7, policyName: "긴 정책 이름", provider: "제공기관", category: "주거", eligibilityStatus: status, conditions, blockingConditions: [conditions[1]] }, open: true }));
    assert.ok(markup.includes(display.eligibilityGuidance(status)));
    for (const condition of conditions) {
      assert.ok(markup.includes(display.evaluationLabel(condition.status)));
      assert.ok(markup.includes(condition.message));
    }
    assert.match(markup, /href="\/policies\/7"/);
    assert.doesNotMatch(markup, /<summary[^>]*>[\s\S]*?<a[\s\S]*?<\/summary>/);
  }
});
test("an unprepared policy asks for official confirmation without suggesting that profile edits will resolve it", () => {
  const markup = renderToStaticMarkup(React.createElement(module.exports.AnalysisCard, { analysis: { policyId: 7, policyName: "정책", provider: "기관", category: "주거", eligibilityStatus: "UNKNOWN", conditions: [{ field: "MANUAL_REVIEW", status: "UNKNOWN", description: "구조화된 자격조건이 아직 없습니다." }], blockingConditions: [] }, open: true }));
  assert.match(markup, /공식 안내에서 조건을 확인/);
  assert.doesNotMatch(markup, /구조화된|보완한 뒤/);
  assert.match(markup, /추가 정보 필요/);
  assert.match(markup, /href="\/policies\/7"/);
});
