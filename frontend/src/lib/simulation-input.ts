import type { RegionCode, UserProfile } from "./types";

export type SimulationEvent = "EMPLOYMENT" | "INCOME" | "INDEPENDENCE" | "MARRIAGE" | "CHILDBIRTH";
export type SimulationDraft = { event: SimulationEvent; income: string; weeklyHours: string; region: RegionCode };

export function simulationInputError(draft: SimulationDraft): string | null {
  if (draft.event === "EMPLOYMENT" || draft.event === "INCOME") {
    const amount = Number(draft.income);
    if (!draft.income.trim() || !Number.isSafeInteger(amount) || amount < 0) return "월 개인소득을 0 이상의 정수로 입력해 주세요.";
  }
  if (draft.event === "EMPLOYMENT") {
    const hours = Number(draft.weeklyHours);
    if (!draft.weeklyHours.trim() || !Number.isInteger(hours) || hours < 0 || hours > 168) return "주당 근로시간을 0~168 사이의 정수로 입력해 주세요.";
  }
  return null;
}

export function simulationChanges(draft: SimulationDraft, profile: UserProfile): Partial<UserProfile> {
  switch (draft.event) {
    case "EMPLOYMENT": return { employmentStatus: "EMPLOYED", personalMonthlyIncome: Number(draft.income), weeklyWorkHours: Number(draft.weeklyHours) };
    case "INCOME": return { personalMonthlyIncome: Number(draft.income) };
    case "INDEPENDENCE": return { regionCode: draft.region, housingType: "RENT", householdType: "SINGLE" };
    case "MARRIAGE": return { maritalStatus: "MARRIED", householdType: "COUPLE", householdSize: 2 };
    case "CHILDBIRTH": return { maritalStatus: "MARRIED", childrenCount: (profile.childrenCount ?? 0) + 1 };
  }
}
