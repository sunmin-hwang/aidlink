import assert from "node:assert/strict";
import { test } from "node:test";
import { analysisHref, readAnalysisLocation } from "../src/lib/analysis-links.ts";
test("analysis location restores Korean filters and page without serializing profile or results", () => {
  const filters = { status: "UNKNOWN", category: "주거 & 자립", region: "SEOUL", sort: "name", profile: { personalMonthlyIncome: 1234567 }, content: [{ policyId: 7 }] };
  const href = analysisHref(filters, 3);
  assert.deepEqual(readAnalysisLocation(href.split("?")[1]), { page: 3, filters: { status: "UNKNOWN", category: "주거 & 자립", region: "SEOUL", sort: "name" } });
  assert.doesNotMatch(href, /profile|1234567|content|policyId/);
});
test("only an explicit analyzed location restores a request and invalid enum/page values default safely", () => {
  assert.equal(readAnalysisLocation("?page=2"), null);
  for (const page of ["0", "-1", "NaN", "2147483648", "999999999999999999999"])
    assert.deepEqual(readAnalysisLocation(`?analyzed=1&page=${page}&status=bad&sort=bad`), { page: 1, filters: { status: "", category: "", region: "", sort: "recommended" } });
});
