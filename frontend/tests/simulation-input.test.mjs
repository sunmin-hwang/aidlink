import assert from "node:assert/strict";
import { test } from "node:test";
import { simulationChanges, simulationInputError } from "../src/lib/simulation-input.ts";

const draft = {
  event: "EMPLOYMENT", income: "0", weeklyHours: "0", region: "", housingType: "", householdType: "",
  maritalStatus: "", marriageHouseholdType: "", householdSize: "", childrenCount: "",
};
test("simulation distinguishes zero from missing values and rejects invalid numeric inputs", () => {
  assert.equal(simulationInputError(draft), null);
  for (const income of ["", " ", "-1", "NaN", "Infinity", "1.2", "9007199254740992"])
    assert.ok(simulationInputError({ ...draft, income }));
  for (const weeklyHours of ["", "-1", "169", "1.5", "Infinity"])
    assert.ok(simulationInputError({ ...draft, weeklyHours }));
  assert.equal(simulationInputError({ ...draft, weeklyHours: "168" }), null);
  assert.equal(simulationInputError({ ...draft, event: "MARRIAGE", income: "", weeklyHours: "" }), null);
});
test("employment and income send the requested values including zero", () => {
  assert.deepEqual(simulationChanges(draft), { employmentStatus: "EMPLOYED", personalMonthlyIncome: 0, weeklyWorkHours: 0 });
  assert.deepEqual(simulationChanges({ ...draft, event: "INCOME" }), { personalMonthlyIncome: 0 });
});

test("a move changes only the independently selected profile fields", () => {
  const move = { ...draft, event: "INDEPENDENCE" };
  assert.deepEqual(simulationChanges(move), {});
  assert.deepEqual(simulationChanges({ ...move, region: "BUSAN" }), { regionCode: "BUSAN" });
  assert.deepEqual(simulationChanges({ ...move, housingType: "OWNED" }), { housingType: "OWNED" });
  assert.deepEqual(simulationChanges({ ...move, householdType: "SINGLE" }), { householdType: "SINGLE" });
  assert.deepEqual(simulationChanges({ ...move, region: "BUSAN", housingType: "OWNED", householdType: "SINGLE" }),
    { regionCode: "BUSAN", housingType: "OWNED", householdType: "SINGLE" });
});

test("marriage changes only fields selected for marriage", () => {
  const marriage = { ...draft, event: "MARRIAGE", householdType: "SINGLE" };
  assert.deepEqual(simulationChanges(marriage), {});
  assert.deepEqual(simulationChanges({ ...marriage, maritalStatus: "MARRIED" }), { maritalStatus: "MARRIED" });
  assert.deepEqual(simulationChanges({ ...marriage, marriageHouseholdType: "COUPLE" }), { householdType: "COUPLE" });
  assert.deepEqual(simulationChanges({ ...marriage, householdSize: "4" }), { householdSize: 4 });
});

test("birth only applies an explicit child count, and both counts require valid integers", () => {
  const birth = { ...draft, event: "CHILDBIRTH", maritalStatus: "MARRIED", marriageHouseholdType: "COUPLE", householdSize: "4" };
  assert.deepEqual(simulationChanges(birth), {});
  assert.deepEqual(simulationChanges({ ...birth, childrenCount: "0" }), { childrenCount: 0 });
  assert.deepEqual(simulationChanges({ ...birth, childrenCount: "3" }), { childrenCount: 3 });
  assert.equal(simulationInputError({ ...birth, childrenCount: "0" }), null);
  assert.equal(simulationInputError({ ...birth, event: "MARRIAGE", householdSize: "1" }), null);
  assert.ok(simulationInputError({ ...birth, event: "MARRIAGE", householdSize: "0" }));
  for (const value of ["-1", "1.5", "2147483648", " "]) {
    assert.ok(simulationInputError({ ...birth, childrenCount: value }));
    assert.ok(simulationInputError({ ...birth, event: "MARRIAGE", householdSize: value }));
  }
});
