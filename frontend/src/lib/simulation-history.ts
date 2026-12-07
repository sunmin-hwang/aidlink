import type { SimulationDraft } from "./simulation-input";
import type { SimulationChangeStatus, SimulationSort } from "./types";

export type SimulationFilters = { status: "" | SimulationChangeStatus; sort: SimulationSort };
export const initialSimulationFilters: SimulationFilters = { status: "", sort: "importance" };
export type SimulationHistory = { draft: SimulationDraft; filters: SimulationFilters; page: number; compared: boolean };

export function readSimulationHistory(state: unknown): SimulationHistory | null {
  if (!state || typeof state !== "object") return null;
  const saved = (state as Record<string, unknown>).aidlinkSimulation;
  if (!saved || typeof saved !== "object") return null;
  const { version, draft, filters, page, compared } = saved as Record<string, unknown>;
  if (version !== 1 || !draft || typeof draft !== "object" || !filters || typeof filters !== "object") return null;
  const input = draft as Record<string, unknown>;
  const filter = filters as Record<string, unknown>;
  // Older move drafts stored only the region and implied renting as a single household.
  const legacyDraft = input.housingType === undefined && input.householdType === undefined;
  const legacyMove = legacyDraft && input.event === "INDEPENDENCE";
  const housingType = input.housingType === undefined ? (legacyMove ? "RENT" : "") : input.housingType;
  const householdType = input.householdType === undefined ? (legacyMove ? "SINGLE" : "") : input.householdType;
  const legacyMarriage = input.event === "MARRIAGE" && input.maritalStatus === undefined
    && input.marriageHouseholdType === undefined && input.householdSize === undefined;
  // Old birth comparisons changed marital status and had no explicit target child count.
  const legacyBirth = input.event === "CHILDBIRTH" && input.childrenCount === undefined;
  const maritalStatus = input.maritalStatus === undefined ? (legacyMarriage ? "MARRIED" : "") : input.maritalStatus;
  const marriageHouseholdType = input.marriageHouseholdType === undefined ? (legacyMarriage ? "COUPLE" : "") : input.marriageHouseholdType;
  const householdSize = input.householdSize === undefined ? (legacyMarriage ? "2" : "") : input.householdSize;
  const childrenCount = input.childrenCount === undefined ? "" : input.childrenCount;
  if (!["EMPLOYMENT", "INCOME", "INDEPENDENCE", "MARRIAGE", "CHILDBIRTH"].includes(String(input.event))
    || typeof input.income !== "string" || input.income.length > 32
    || typeof input.weeklyHours !== "string" || input.weeklyHours.length > 32
    || typeof input.region !== "string" || input.region.length > 20
    || typeof housingType !== "string" || housingType.length > 20
    || typeof householdType !== "string" || householdType.length > 20
    || (maritalStatus !== "" && maritalStatus !== "MARRIED")
    || typeof marriageHouseholdType !== "string" || marriageHouseholdType.length > 20
    || typeof householdSize !== "string" || householdSize.length > 32
    || typeof childrenCount !== "string" || childrenCount.length > 32
    || !["", "NEWLY_ELIGIBLE", "LOST_ELIGIBILITY", "UNCHANGED_ELIGIBLE", "UNKNOWN_CHANGED", "UNCHANGED_NOT_ELIGIBLE"].includes(String(filter.status))
    || !["importance", "name"].includes(String(filter.sort))
    || !Number.isInteger(page) || Number(page) < 1 || Number(page) > 2147483647 || typeof compared !== "boolean") return null;
  return {
    draft: {
      event: input.event as SimulationDraft["event"],
      income: input.income,
      weeklyHours: input.weeklyHours,
      region: legacyDraft && !legacyMove ? "" : input.region as SimulationDraft["region"],
      housingType,
      householdType,
      maritalStatus,
      marriageHouseholdType,
      householdSize,
      childrenCount,
    },
    filters: legacyBirth ? initialSimulationFilters : { status: filter.status as SimulationFilters["status"], sort: filter.sort as SimulationSort },
    page: legacyBirth ? 1 : Number(page), compared: !legacyBirth && compared,
  };
}

export function saveSimulationHistory(value: SimulationHistory, history: Pick<History, "state" | "replaceState">): void {
  // Keep the draft in this browser history entry, never in a URL or API query.
  // Preserve Next.js history fields. Store neither result pages nor full profiles.
  history.replaceState({ ...history.state, aidlinkSimulation: { version: 1, ...value } }, "");
}
