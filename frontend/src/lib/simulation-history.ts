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
  if (!["EMPLOYMENT", "INCOME", "INDEPENDENCE", "MARRIAGE", "CHILDBIRTH"].includes(String(input.event))
    || typeof input.income !== "string" || input.income.length > 32
    || typeof input.weeklyHours !== "string" || input.weeklyHours.length > 32
    || typeof input.region !== "string" || input.region.length > 20
    || !["", "NEWLY_ELIGIBLE", "LOST_ELIGIBILITY", "UNCHANGED_ELIGIBLE", "UNKNOWN_CHANGED", "UNCHANGED_NOT_ELIGIBLE"].includes(String(filter.status))
    || !["importance", "name"].includes(String(filter.sort))
    || !Number.isInteger(page) || Number(page) < 1 || Number(page) > 2147483647 || typeof compared !== "boolean") return null;
  return {
    draft: { event: input.event as SimulationDraft["event"], income: input.income, weeklyHours: input.weeklyHours, region: input.region as SimulationDraft["region"] },
    filters: { status: filter.status as SimulationFilters["status"], sort: filter.sort as SimulationSort },
    page: Number(page), compared,
  };
}

export function saveSimulationHistory(value: SimulationHistory, history: Pick<History, "state" | "replaceState">): void {
  // Keep the draft in this browser history entry, never in a URL or API query.
  // Preserve Next.js history fields. Store neither result pages nor full profiles.
  history.replaceState({ ...history.state, aidlinkSimulation: { version: 1, ...value } }, "");
}
