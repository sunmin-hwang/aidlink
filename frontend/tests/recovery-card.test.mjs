import assert from "node:assert/strict";
import { test } from "node:test";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { URL } from "node:url";
import React from "react";
import { renderToStaticMarkup } from "react-dom/server";
import ts from "typescript";

// Render the production TSX without a browser or an authentication mutation.
const require = createRequire(import.meta.url);
const compiled = ts.transpileModule(readFileSync(new URL("../src/components/RecoveryCard.tsx", import.meta.url), "utf8"), {
  compilerOptions: {module:ts.ModuleKind.CommonJS, jsx:ts.JsxEmit.ReactJSX, esModuleInterop:true},
}).outputText;
const componentModule = {exports:{}};
new Function("require", "module", "exports", compiled)(require, componentModule, componentModule.exports);
const {RecoveryCard, RecoveryCompletion} = componentModule.exports;

test("completion renders an announced result and explicit login action with the final step", () => {
  const markup = renderToStaticMarkup(React.createElement(RecoveryCard, {
    title:"비밀번호를 변경했어요", description:"새 비밀번호로 다시 로그인해 주세요.", step:3, showLoginLink:false,
  }, React.createElement(RecoveryCompletion)));
  assert.match(markup, /aria-labelledby="recovery-title"/);
  assert.match(markup, /id="recovery-title" tabindex="-1"/);
  assert.equal((markup.match(/aria-current="step"/g) ?? []).length, 1);
  assert.match(markup, /role="status"/);
  assert.match(markup, /로그인하러 가기/);
  assert.match(markup, /href="\/auth\/recover"/);
  assert.doesNotMatch(markup, /<form|<input|http-equiv="refresh"/);
});
