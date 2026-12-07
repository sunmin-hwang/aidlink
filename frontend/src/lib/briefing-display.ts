import type { Policy } from "./types";

export type BriefingSummary = { id: string; status: "COMPLETED" | "FAILED"; createdAt: string };
type BriefingApplicationDetails = {
  matches: string[];
  changes: string[];
  selectionSignals: string[];
  target: string | null;
  method: string | null;
  documents: string | null;
};
export type BriefingItem = Pick<Policy, "applicationStart" | "applicationEnd" | "applicationPeriod" | "sourceUrl" | "applicationUrl">
  & { policyId: number; name: string; provider: string; category: string; status: string; reason: string; checkConditions: string[];
      applicationDetails?: BriefingApplicationDetails | null };
export type BriefingReport = BriefingSummary & { pdfFilename?: string; failureMessage: string | null; content: null | {
  evaluationDate: string; regionCode: string | null; evaluatedCount: number;
  candidateLimitReached: boolean; guidance: string; items: BriefingItem[];
} };

export const briefingStatusLabel: Record<string, string> = { ELIGIBLE: "조건 충족 가능성", NEAR_MISS: "부족 조건 확인", UNKNOWN: "추가 확인 필요", NOT_ELIGIBLE: "현재 신청 어려움" };
export const briefingDateLabel = (value: string) => new Date(value).toLocaleString("ko-KR", { timeZone: "Asia/Seoul" });
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export function readBriefingId(search: string): string | null {
  const id = new URLSearchParams(search).get("report");
  return id && uuid.test(id) ? id : null;
}
export function briefingHref(id: string | null): string {
  return id && uuid.test(id) ? `/briefings?report=${encodeURIComponent(id)}` : "/briefings";
}

export function briefingFailureGuidance(subscribed: boolean, trialUsed: boolean): string {
  if (subscribed) return "다음 일정에 다시 생성합니다.";
  if (trialUsed) return "지난 실패 이력입니다. 성공한 브리핑을 선택해 주세요.";
  return "체험 횟수는 유지됩니다. 받을 일정을 다시 설정해 주세요.";
}
