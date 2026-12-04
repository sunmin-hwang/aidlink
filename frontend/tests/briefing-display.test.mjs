import assert from "node:assert/strict";
import { test } from "node:test";
import { readBriefingId, briefingHref, briefingFailureGuidance } from "../src/lib/briefing-display.ts";
test("report links restore only UUID identifiers and reject malformed selections",()=>{
 const id="00000000-0000-0000-0000-000000000001";
 assert.equal(readBriefingId(briefingHref(id).split("?")[1]),id);
 for(const input of ["", "?report=../../admin", "?report=<script>", "?report=undefined"]) assert.equal(readBriefingId(input),null);
 assert.equal(briefingHref("bad"),"/briefings");
});

test("failure guidance never suggests another trial after a later successful report",()=>{
 assert.match(briefingFailureGuidance(false,false),/체험 횟수는 유지/);
 assert.match(briefingFailureGuidance(false,true),/성공한 브리핑을 선택/);
 assert.doesNotMatch(briefingFailureGuidance(false,true),/일정을 다시 설정/);
 assert.match(briefingFailureGuidance(true,true),/다음 일정/);
});
