import assert from "node:assert/strict";
import { test } from "node:test";
import { officialUpdateDate, collectionCheckedAt } from "../src/lib/policy-display.ts";

test("official calendar dates stay Korean dates in a UTC server process", () => {
  assert.equal(officialUpdateDate("2026-08-10T15:00:00Z"), "2026. 8. 11.");
  assert.equal(officialUpdateDate("2026-08-11T23:30:00-04:00"), "2026. 8. 12.");
});

test("collection checks retain a time and never substitute an absent official date", () => {
  assert.match(collectionCheckedAt("2026-12-02T04:00:46Z"), /2026\. 12\. 2\..*1:00:46/);
  for (const value of [null, undefined, "", "invalid"]) {
    assert.equal(officialUpdateDate(value), "정보 없음");
    assert.equal(collectionCheckedAt(value), "정보 없음");
  }
});
