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
