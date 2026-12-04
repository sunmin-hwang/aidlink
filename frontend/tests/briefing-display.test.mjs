import assert from "node:assert/strict";
import { test } from "node:test";
import { readBriefingId, briefingHref } from "../src/lib/briefing-display.ts";
test("report links restore only UUID identifiers and reject malformed selections",()=>{
 const id="00000000-0000-0000-0000-000000000001";
 assert.equal(readBriefingId(briefingHref(id).split("?")[1]),id);
 for(const input of ["", "?report=../../admin", "?report=<script>", "?report=undefined"]) assert.equal(readBriefingId(input),null);
 assert.equal(briefingHref("bad"),"/briefings");
});
