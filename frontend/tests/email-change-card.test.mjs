import assert from "node:assert/strict";
import { test } from "node:test";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { URL } from "node:url";
import React from "react";
import { renderToStaticMarkup } from "react-dom/server";
import ts from "typescript";

const componentModule={exports:{}};
const compiled=ts.transpileModule(readFileSync(new URL("../src/components/EmailChangeCard.tsx",import.meta.url),"utf8"),{
  compilerOptions:{module:ts.ModuleKind.CommonJS,jsx:ts.JsxEmit.ReactJSX,esModuleInterop:true},
}).outputText;
new Function("require","module","exports",compiled)(createRequire(import.meta.url),componentModule,componentModule.exports);
const {EmailChangeCard}=componentModule.exports;
const defaults={currentEmail:"owner@example.test",password:"",email:"",code:"",sentEmail:"new@example.test",expiresAt:"2026-12-03T00:30:00Z",busy:false,remaining:0,error:"",notice:""};
const render=(props)=>renderToStaticMarkup(React.createElement(EmailChangeCard,{...defaults,...props}));

test("each email stage presents only its current form and one announced progress step",()=>{
  for(const stage of [1,2,3,4]) {
    const html=render({stage});
    assert.equal((html.match(/<form/g)??[]).length,stage===4?0:1);
    assert.equal((html.match(/aria-current="step"/g)??[]).length,1);
    if(stage!==1) assert.doesNotMatch(html,/id="email-change-password"/);
    if(stage!==2) assert.doesNotMatch(html,/id="email-change-address"/);
    if(stage!==3) assert.doesNotMatch(html,/id="email-change-code"/);
  }
});
test("code confirmation shows destination, Korean expiry, consequences and bounded resend state",()=>{
  const html=render({stage:3,remaining:42});
  assert.match(html,/new@example.test/);
  assert.match(html,/09:30/);
  assert.match(html,/42초 후/);
  assert.match(html,/pattern="\[0-9\]\{6\}"/);
  assert.match(html,/inputMode="numeric"/);
  assert.match(html,/미발송 브리핑은 취소/);
  assert.match(html,/disabled=""[^>]*>.*이메일 변경 확정/);
});
test("completion offers explicit login while unavailable account loading offers a retry",()=>{
  const complete=render({stage:4});
  assert.match(complete,/role="status"/);assert.match(complete,/href="\/auth"/);
  assert.doesNotMatch(complete,/owner@example.test|new@example.test|<input|<form/);
  const failed=render({stage:1,currentEmail:"",error:"계정 정보를 불러오지 못했습니다."});
  assert.match(failed,/role="alert"/);assert.match(failed,/계정 정보 다시 불러오기/);
  assert.match(failed,/aria-describedby="email-change-error"/);
});
