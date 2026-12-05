import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { test } from "node:test";
import { URL } from "node:url";
import ts from "typescript";

const require = createRequire(import.meta.url);
const { NextRequest } = require("next/server");
const compiled = ts.transpileModule(readFileSync(new URL("../src/proxy.ts", import.meta.url), "utf8"), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
}).outputText;

function proxyWithFetch(fetch) {
  const module = { exports: {} };
  new Function("require", "module", "exports", "fetch", compiled)(require, module, module.exports, fetch);
  return module.exports.proxy;
}

function withCookie(path, cookie) {
  return new NextRequest(`https://aidlink.test${path}`, { headers: { cookie } });
}

test("a CSRF cookie alone cannot initiate a session lookup", async () => {
  let lookups = 0;
  const proxy = proxyWithFetch(async () => { lookups++; throw new Error("Unexpected auth lookup"); });
  const response = await proxy(withCookie("/briefings?report=sample", "XSRF-TOKEN=fixture"));
  assert.equal(lookups, 0);
  const location = new URL(response.headers.get("location"));
  assert.equal(location.pathname, "/auth");
  assert.equal(location.searchParams.get("next"), "/briefings?report=sample");
});

test("a temporary session service error preserves the current location for retry", async () => {
  const proxy = proxyWithFetch(async () => ({ ok: false, status: 503 }));
  const response = await proxy(withCookie("/briefings?report=sample", "JSESSIONID=fixture"));
  assert.equal(response.status, 503);
  assert.equal(response.headers.get("location"), null);
  assert.equal(response.headers.get("cache-control"), "no-store");
  assert.match(await response.text(), /다시 시도/);
});

test("valid and expired sessions still rely on backend validation", async () => {
  let authenticated = true;
  const proxy = proxyWithFetch(async () => ({ ok: true, status: 200, json: async () => ({ authenticated, roles: ["ROLE_USER"] }) }));
  const userRequest = withCookie("/policies?q=청년", "JSESSIONID=fixture");
  assert.equal((await proxy(userRequest)).headers.get("x-middleware-next"), "1");
  const adminResponse = await proxy(withCookie("/admin", "JSESSIONID=fixture"));
  assert.equal(new URL(adminResponse.headers.get("location")).pathname, "/policies");
  authenticated = false;
  const expired = new URL((await proxy(userRequest)).headers.get("location"));
  assert.equal(expired.searchParams.get("next"), "/policies?q=%EC%B2%AD%EB%85%84");
});
