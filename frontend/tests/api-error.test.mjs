import assert from "node:assert/strict";
import { test } from "node:test";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { URL } from "node:url";
import ts from "typescript";
const {Response}=globalThis;

const compiled=ts.transpileModule(readFileSync(new URL("../src/lib/api.ts",import.meta.url),"utf8"),{
  compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2022},
}).outputText;
const componentModule={exports:{}};
new Function("require","module","exports",compiled)(createRequire(import.meta.url),componentModule,componentModule.exports);
const {ApiError,parseApiResponse}=componentModule.exports;

test("recovery routing receives a structured code without inferring it from translated messages",async()=>{
  await assert.rejects(parseApiResponse(new Response(JSON.stringify({code:"ACCOUNT_RECOVERY_REQUIRED",message:"복구 필요"}),{status:409})),
    error=>error instanceof ApiError && error.status===409 && error.code==="ACCOUNT_RECOVERY_REQUIRED");
});

test("ordinary credential errors and malformed codes cannot become recovery routing codes",async()=>{
  for(const body of [{message:"로그인 실패"},{message:"로그인 실패",code:{value:"ACCOUNT_RECOVERY_REQUIRED"}}]) {
    await assert.rejects(parseApiResponse(new Response(JSON.stringify(body),{status:401})),
      error=>error instanceof ApiError && error.status===401 && error.code===undefined);
  }
});
