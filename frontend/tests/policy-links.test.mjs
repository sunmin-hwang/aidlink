import assert from "node:assert/strict";
import { test } from "node:test";
import { policyUrl, policyLinks } from "../src/lib/policy-links.ts";

test("home pages and unverified application sites never claim a direct application form", () => {
  for (const url of ["https://www.bokjiro.go.kr/", "https://portal.or.kr/index.do", "https://portal.or.kr/service/main.jsp"]) {
    assert.equal(policyLinks(url, "").application.label, "기관·서비스 홈페이지");
  }
  for (const url of ["https://portal.or.kr/search?q=지원", "https://portal.or.kr/login", "https://portal.or.kr/apply/123"]) {
    assert.equal(policyLinks(url, "").application.label, "신청 안내·사이트 확인");
  }
});

test("a shared source link appears once and preserves policy-specific query parameters", () => {
  const source = "https://www.nts.go.kr/nts/cm/cntnts/cntntsView.do?mi=40397&cntntsId=238977";
  assert.deepEqual(policyLinks(source, source), {source: {url: source, label: "정책 원문 보기"}, application: null});
  assert.equal(policyLinks("", "https://portal.or.kr/").source.label, "기관·서비스 홈페이지");
});

test("the final Government24 policy detail appears as a source link", () => {
  const source = "https://plus.gov.kr/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl/?svcSeq=1&bnefType=all&svcId=A";
  assert.equal(policyLinks("", source).source.url, source);
  assert.equal(policyUrl(source + "&svcId=B"), null);
});

test("unsafe, placeholder and retired links stay hidden without inventing a cause", () => {
  for (const url of ["", "broken", "javascript:alert(1)", "https://user:secret@portal.or.kr/", "https://example.go.kr/test", "https://plus.gov.kr/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl?svcId=1", "https://www.gov.kr/portal/rcvfvrSvc/dtlEx/1"]) {
    assert.equal(policyUrl(url), null);
    assert.deepEqual(policyLinks(url, url), {source: null, application: null});
  }
});
