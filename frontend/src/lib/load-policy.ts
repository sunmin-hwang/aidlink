import type { Policy } from "./types";

export async function fetchPolicy(id: string, baseUrl: string, fetcher: typeof fetch = fetch, timeoutMs = 8000): Promise<Policy | null> {
  if (!/^[1-9][0-9]{0,18}$/.test(id) || BigInt(id) > BigInt("9223372036854775807")) return null;
  const response = await fetcher(`${baseUrl}/api/v1/policies/${id}`, {
    cache: "no-store", signal: AbortSignal.timeout(timeoutMs),
  });
  if (response.status === 404) return null;
  if (!response.ok) throw new Error(`Policy lookup failed (${response.status})`);
  return await response.json() as Policy;
}
