export const POLICY_FILTER_NAMES = [
  "q", "category", "region", "provider", "age", "employment",
  "householdType", "openOnly", "sort",
] as const;

export type PolicySearchParams = Record<string, string | string[] | undefined>;

export function firstSearchValue(value: string | string[] | undefined): string {
  return Array.isArray(value) ? value[0] ?? "" : value ?? "";
}

export function parsePolicyPage(value: string): number {
  if (!/^\d+$/.test(value)) return 1;
  const page = Number(value);
  return Number.isSafeInteger(page) && page >= 1 ? page : 1;
}

export function policyDetailHref(id: number, searchHref: string): string {
  const detail = `/policies/${id}`;
  return searchHref === "/policies" ? detail : `${detail}?${new URLSearchParams({ from: searchHref })}`;
}

export function policySearchReturnHref(from: string): string {
  if (!from.startsWith("/policies?")) return "/policies";
  const query = new URLSearchParams(from.slice("/policies?".length));
  const params = Object.fromEntries(POLICY_FILTER_NAMES.map(name => [name, query.get(name) ?? ""]));
  return policiesHref(params, parsePolicyPage(query.get("page") ?? ""));
}

export function policiesHref(params: PolicySearchParams, page = 1, omit: readonly string[] = []): string {
  const query = new URLSearchParams();
  for (const name of POLICY_FILTER_NAMES) {
    const value = firstSearchValue(params[name]);
    if (value && !omit.includes(name)) query.set(name, value);
  }
  if (page > 1) query.set("page", String(page));
  const serialized = query.toString();
  return serialized ? `/policies?${serialized}` : "/policies";
}
