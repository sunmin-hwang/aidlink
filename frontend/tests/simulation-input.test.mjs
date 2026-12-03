import assert from "node:assert/strict";
import { test } from "node:test";
import { simulationChanges, simulationInputError } from "../src/lib/simulation-input.ts";

const draft = { event: "EMPLOYMENT", income: "0", weeklyHours: "0", region: "SEOUL" };
test("simulation distinguishes zero from missing values and rejects invalid numeric inputs", () => {
  assert.equal(simulationInputError(draft), null);
  for (const income of ["", " ", "-1", "NaN", "Infinity", "1.2", "9007199254740992"])
    assert.ok(simulationInputError({ ...draft, income }));
  for (const weeklyHours of ["", "-1", "169", "1.5", "Infinity"])
    assert.ok(simulationInputError({ ...draft, weeklyHours }));
  assert.equal(simulationInputError({ ...draft, weeklyHours: "168" }), null);
  assert.equal(simulationInputError({ ...draft, event: "MARRIAGE", income: "", weeklyHours: "" }), null);
});
test("all five event patches preserve saved profile values and existing simulation semantics", () => {
  const profile = Object.freeze({ personalMonthlyIncome: 123, childrenCount: 2 });
  assert.deepEqual(simulationChanges(draft, profile), { employmentStatus: "EMPLOYED", personalMonthlyIncome: 0, weeklyWorkHours: 0 });
  assert.deepEqual(simulationChanges({ ...draft, event: "INCOME" }, profile), { personalMonthlyIncome: 0 });
  assert.deepEqual(simulationChanges({ ...draft, event: "INDEPENDENCE" }, profile), { regionCode: "SEOUL", housingType: "RENT", householdType: "SINGLE" });
  assert.deepEqual(simulationChanges({ ...draft, event: "MARRIAGE" }, profile), { maritalStatus: "MARRIED", householdType: "COUPLE", householdSize: 2 });
  assert.deepEqual(simulationChanges({ ...draft, event: "CHILDBIRTH" }, profile), { maritalStatus: "MARRIED", childrenCount: 3 });
  assert.equal(profile.childrenCount, 2);
});
