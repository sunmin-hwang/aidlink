export async function fetchPolicyCategories(
  baseUrl: string,
  fetcher: typeof fetch = fetch,
  timeoutMs = 8000,
): Promise<string[] | null> {
  try {
    const response = await fetcher(`${baseUrl}/api/v1/policies/categories`, {
      cache: "no-store", signal: AbortSignal.timeout(timeoutMs),
    });
    if (!response.ok) return null;
    const categories: unknown = await response.json();
    return Array.isArray(categories) && categories.every(value => typeof value === "string" && value.trim())
      ? categories : null;
  } catch {
    return null;
  }
}
