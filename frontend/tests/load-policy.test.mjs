import assert from "node:assert/strict";
import { test } from "node:test";
import { setTimeout, clearTimeout } from "node:timers";
import { fetchPolicy } from "../src/lib/load-policy.ts";
const { Response } = globalThis;

test("only a missing policy returns null; server errors and malformed responses remain errors", async () => {
  assert.equal(await fetchPolicy("123", "http://backend", async () => new Response(null, {status:404})), null);
  for (const status of [400, 401, 403, 429, 500, 502, 503, 504]) {
    await assert.rejects(fetchPolicy("123", "http://backend", async () => new Response(null, {status})), /Policy lookup failed/);
  }
  await assert.rejects(fetchPolicy("123", "http://backend", async () => new Response("invalid json")));
  for (const id of ["0", "-1", "abc", "../auth", "9223372036854775808"]) {
    assert.equal(await fetchPolicy(id, "http://backend", () => {throw new Error("must not fetch");}), null);
  }
});

test("network failures and deadlines can be retried with a fresh uncached request", async () => {
  await assert.rejects(fetchPolicy("123", "http://backend", async () => {throw new TypeError("fetch failed");}));
  // Keep the event loop alive because AbortSignal.timeout uses an unref'd timer.
  const keepAlive = setTimeout(() => {}, 1000);
  try {
    await assert.rejects(fetchPolicy("123", "http://backend", (_url, {signal}) => new Promise((_resolve,reject) => {
      signal.addEventListener("abort", () => reject(signal.reason), {once:true});
    }), 5), {name:"TimeoutError"});
  } finally {clearTimeout(keepAlive);}
  let requests = 0;
  const result = await fetchPolicy("123", "http://backend", async (url, options) => {
    requests++;
    assert.equal(url, "http://backend/api/v1/policies/123");
    assert.equal(options.cache, "no-store");
    assert.equal(options.signal.aborted, false);
    return Response.json({id:123, name:"정책"});
  });
  assert.equal(result.id, 123);
  assert.equal(requests, 1);
});
