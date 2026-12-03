import assert from "node:assert/strict";
import { test } from "node:test";
import { readSimulationHistory, saveSimulationHistory } from "../src/lib/simulation-history.ts";

const saved = { draft: { event: "INCOME", income: "1234567", weeklyHours: "40", region: "SEOUL" }, filters: { status: "", sort: "name" }, page: 4, compared: true };
test("browser history restores comparison inputs and page without changing URL or router fields", () => {
  const history = { state: { __NA: true, tree: "next-router-state" }, replaceState(...args) { this.state = args[0]; assert.equal(args.length, 2); } };
  saveSimulationHistory(saved, history);
  assert.equal(history.state.tree, "next-router-state");
  assert.equal(history.state.__NA, true);
  assert.deepEqual(readSimulationHistory(history.state), saved);
  assert.equal(history.state.aidlinkSimulation.profile, undefined);
  assert.equal(history.state.aidlinkSimulation.result, undefined);
});
test("unrelated, invalid or unsupported history never triggers a restored comparison", () => {
  for (const value of [null, {}, { aidlinkSimulation: {} }, { aidlinkSimulation: { ...saved, version: 2 } }, { aidlinkSimulation: { ...saved, version: 1, page: -1 } }, { aidlinkSimulation: { ...saved, version: 1, page: 2147483648 } }, { aidlinkSimulation: { ...saved, version: 1, filters: { status: "BAD", sort: "name" } } }])
    assert.equal(readSimulationHistory(value), null);
});
