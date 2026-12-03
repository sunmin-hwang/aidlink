export const POLICY_FILTER_NAMES = [
  "q", "category", "region", "provider", "age", "employment",
  "householdType", "openOnly", "sort",
] as const;

export type PolicySearchParams = Record<string, string | string[] | undefined>;

export function firstSearchValue(value: string | string[] | undefined): string {
  return Array.isArray(value) ? value[0] ?? "" : value ?? "";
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
