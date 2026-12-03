import type { EligibilityAnalysisSort, EligibilityStatus } from "./types";

export type AnalysisFilters = {
  status: "" | EligibilityStatus;
  category: string;
  region: string;
  sort: EligibilityAnalysisSort;
};
export type AnalysisLocation = { page: number; filters: AnalysisFilters };
export const initialAnalysisFilters: AnalysisFilters = { status: "", category: "", region: "", sort: "recommended" };

export function analysisHref(filters: AnalysisFilters, page = 1): string {
  const query = new URLSearchParams({ analyzed: "1" });
  for (const name of ["status", "category", "region"] as const) {
    if (filters[name]) query.set(name, filters[name]);
  }
  if (filters.sort !== "recommended") query.set("sort", filters.sort);
  if (page > 1) query.set("page", String(page));
  return `/analysis?${query}`;
}

export function readAnalysisLocation(search: string): AnalysisLocation | null {
  const query = new URLSearchParams(search);
  if (query.get("analyzed") !== "1") return null;
  const status = query.get("status") ?? "";
  const sort = query.get("sort") ?? "recommended";
  const pageValue = query.get("page") ?? "1";
  const page = /^\d+$/.test(pageValue) ? Number(pageValue) : 1;
  return {
    page: Number.isSafeInteger(page) && page >= 1 && page <= 2147483647 ? page : 1,
    filters: {
      status: ["ELIGIBLE", "NEAR_MISS", "UNKNOWN", "NOT_ELIGIBLE"].includes(status) ? status as EligibilityStatus : "",
      category: query.get("category") ?? "",
      region: query.get("region") ?? "",
      sort: ["recommended", "missing_count", "deadline", "name"].includes(sort) ? sort as EligibilityAnalysisSort : "recommended",
    },
  };
}
