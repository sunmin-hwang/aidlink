import type { RegionCode, UserProfile } from "./types";

export type SimulationEvent = "EMPLOYMENT" | "INCOME" | "INDEPENDENCE" | "MARRIAGE" | "CHILDBIRTH";
export type SimulationDraft = {
  event: SimulationEvent;
  income: string;
  weeklyHours: string;
  region: "" | RegionCode;
  housingType: string;
  householdType: string;
  maritalStatus: "" | "MARRIED";
  marriageHouseholdType: string;
  householdSize: string;
  childrenCount: string;
};

export const MAX_SIMULATION_COUNT = 2_147_483_647;

function invalidOptionalCount(value: string, minimum: number): boolean {
  if (value === "") return false;
  const count = Number(value);
  return !value.trim() || !Number.isInteger(count) || count < minimum || count > MAX_SIMULATION_COUNT;
}

export function simulationInputError(draft: SimulationDraft): string | null {
  if (draft.event === "EMPLOYMENT" || draft.event === "INCOME") {
    const amount = Number(draft.income);
    if (!draft.income.trim() || !Number.isSafeInteger(amount) || amount < 0) return "월 개인소득을 0 이상의 정수로 입력해 주세요.";
  }
  if (draft.event === "EMPLOYMENT") {
    const hours = Number(draft.weeklyHours);
    if (!draft.weeklyHours.trim() || !Number.isInteger(hours) || hours < 0 || hours > 168) return "주당 근로시간을 0~168 사이의 정수로 입력해 주세요.";
  }
  if (draft.event === "MARRIAGE" && invalidOptionalCount(draft.householdSize, 1)) {
    return "가구원 수를 1명 이상의 정수로 입력해 주세요.";
  }
  if (draft.event === "CHILDBIRTH" && invalidOptionalCount(draft.childrenCount, 0)) {
    return "자녀 수를 0명 이상의 정수로 입력해 주세요.";
  }
  return null;
}

export function simulationChanges(draft: SimulationDraft): Partial<UserProfile> {
  switch (draft.event) {
    case "EMPLOYMENT": return { employmentStatus: "EMPLOYED", personalMonthlyIncome: Number(draft.income), weeklyWorkHours: Number(draft.weeklyHours) };
    case "INCOME": return { personalMonthlyIncome: Number(draft.income) };
    case "INDEPENDENCE":
      return {
        ...(draft.region && { regionCode: draft.region }),
        ...(draft.housingType && { housingType: draft.housingType }),
        ...(draft.householdType && { householdType: draft.householdType }),
      };
    case "MARRIAGE":
      return {
        ...(draft.maritalStatus && { maritalStatus: draft.maritalStatus }),
        ...(draft.marriageHouseholdType && { householdType: draft.marriageHouseholdType }),
        ...(draft.householdSize && { householdSize: Number(draft.householdSize) }),
      };
    case "CHILDBIRTH":
      return draft.childrenCount === "" ? {} : { childrenCount: Number(draft.childrenCount) };
  }
}
