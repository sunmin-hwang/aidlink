import type { Policy } from "./types";

export type BriefingSummary = { id: string; status: "COMPLETED" | "FAILED"; createdAt: string };
export type BriefingItem = Pick<Policy, "applicationStart" | "applicationEnd" | "applicationPeriod" | "sourceUrl" | "applicationUrl">
  & { policyId: number; name: string; provider: string; category: string; status: string; reason: string; checkConditions: string[] };
export type BriefingReport = BriefingSummary & { failureMessage: string | null; content: null | {
  evaluationDate: string; regionCode: string | null; evaluatedCount: number;
  candidateLimitReached: boolean; guidance: string; items: BriefingItem[];
} };

export const briefingStatusLabel: Record<string, string> = { ELIGIBLE: "조건 충족 가능성", NEAR_MISS: "부족 조건 확인", UNKNOWN: "추가 확인 필요" };
export const briefingDateLabel = (value: string) => new Date(value).toLocaleString("ko-KR", { timeZone: "Asia/Seoul" });
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export function readBriefingId(search: string): string | null {
  const id = new URLSearchParams(search).get("report");
  return id && uuid.test(id) ? id : null;
}
export function briefingHref(id: string | null): string {
  return id && uuid.test(id) ? `/briefings?report=${encodeURIComponent(id)}` : "/briefings";
}
