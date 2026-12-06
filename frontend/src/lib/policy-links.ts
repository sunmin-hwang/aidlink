export function policyUrl(value: string | null | undefined): string | null {
  try {
    const url = new URL(value ?? "");
    const host = url.hostname.toLowerCase();
    const placeholder = /(^|\.)example\.(go\.kr|com|org|net)$/.test(host);
    const government24Detail = /^https:\/\/plus\.gov\.kr\/portal\/benefitV2\/benefitTotalSrvcList\/benefitSrvcDtl\/\?svcSeq=[0-9]+&bnefType=all&svcId=[A-Za-z0-9]+$/;
    const retired = ((host === "www.gov.kr" || host === "gov.kr") && url.pathname.startsWith("/portal/rcvfvrSvc/dtlEx/"))
      || (host === "plus.gov.kr" && url.pathname.startsWith("/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl")
        && !government24Detail.test(url.href));
    return ["http:", "https:"].includes(url.protocol) && !url.username && !url.password && !placeholder && !retired
      ? url.toString() : null;
  } catch {
    return null;
  }
}

function homePage(value: string): boolean {
  const url = new URL(value);
  return !url.search && (/^\/*$/.test(url.pathname)
    || /\/(?:index|main)(?:\.(?:do|jsp|html?|php))?\/?$/i.test(url.pathname));
}

export function policyLinks(application: string, source: string) {
  const sourceUrl = policyUrl(source);
  const applicationUrl = policyUrl(application);
  return {
    source: sourceUrl ? { url: sourceUrl, label: homePage(sourceUrl) ? "기관·서비스 홈페이지" : "정책 원문 보기" } : null,
    application: applicationUrl && applicationUrl !== sourceUrl ? {
      url: applicationUrl,
      // The collected URL does not establish that this is a direct application form.
      label: homePage(applicationUrl) ? "기관·서비스 홈페이지" : "신청 안내·사이트 확인",
    } : null,
  };
}
