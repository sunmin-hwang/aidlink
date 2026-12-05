import assert from "node:assert/strict";
import { test } from "node:test";
import { URL } from "node:url";
import { policiesHref, policyDetailHref, policySearchReturnHref } from "../src/lib/policy-search-links.ts";

test("pagination preserves all supported search filters and Korean query text", () => {
  const filters = { q: "청년 & 주거", category: "새 분야", region: "서울", provider: "기관", age: "29", employment: "EMPLOYED", householdType: "SINGLE", openOnly: "true", sort: "deadline" };
  const url = new URL(policiesHref({ ...filters, page: "80", ignored: "value" }, 3), "https://aidlink.test");
  assert.deepEqual(Object.fromEntries(url.searchParams), { ...filters, page: "3" });
});

test("removing one condition resets page and preserves other filters and sort", () => {
  const url = new URL(policiesHref({ q: ["청년", "ignored"], category: "주거", sort: "name", page: "9" }, 1, ["category"]), "https://aidlink.test");
  assert.deepEqual(Object.fromEntries(url.searchParams), { q: "청년", sort: "name" });
  assert.equal(policiesHref({ q: "", page: "9" }), "/policies");
});

test("opening a policy restores the original search page using only supported filters", () => {
  const original = policiesHref({ q: "월세 & 청년", region: "SEOUL", openOnly: "true" }, 2);
  const detail = new URL(policyDetailHref(1365, original), "https://aidlink.test");
  assert.equal(detail.pathname, "/policies/1365");
  assert.equal(policySearchReturnHref(detail.searchParams.get("from")), original);
  assert.equal(policySearchReturnHref("//example.com/policies?"), "/policies");
  assert.equal(policySearchReturnHref("/policies?q=청년&next=//example.com&page=-3"), policiesHref({ q: "청년" }));
});
