import assert from "node:assert/strict";
import { test } from "node:test";
import { fetchPolicyCategories } from "../src/lib/policy-categories.ts";
const { Response, AbortSignal } = globalThis;

test("categories use an uncached bounded request and preserve server category names", async () => {
  const categories = ["주거·자립", "새로운 분야"];
  assert.deepEqual(await fetchPolicyCategories("http://backend", async (url, init) => {
    assert.equal(url, "http://backend/api/v1/policies/categories");
    assert.equal(init.cache, "no-store");
    assert.ok(init.signal instanceof AbortSignal);
    return Response.json(categories);
  }), categories);
  assert.deepEqual(await fetchPolicyCategories("", async () => Response.json([])), []);
});

test("category HTTP errors, invalid JSON and invalid category entries are failures", async () => {
  for (const response of [new Response("{}", { status: 503 }), new Response("invalid"), Response.json({ categories: [] }), Response.json(["주거", 3]), Response.json([" "])]) {
    assert.equal(await fetchPolicyCategories("", async () => response), null);
  }
});

test("network and deadline failures resolve to a recoverable category failure", async () => {
  assert.equal(await fetchPolicyCategories("", async () => { throw new TypeError("connection failed"); }), null);
  // Keep the test event loop alive while the production AbortSignal deadline fires.
  const { setTimeout } = await import("node:timers/promises");
  const result = fetchPolicyCategories("", async (_url, init) => {
    await setTimeout(1000, undefined, { signal: init.signal });
    return Response.json([]);
  }, 10);
  assert.equal(await result, null);
});
