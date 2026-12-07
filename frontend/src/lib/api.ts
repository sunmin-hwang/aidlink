export const clientApiBaseUrl =
  process.env.NEXT_PUBLIC_API_BASE_URL ?? "";

export const serverApiBaseUrl =
  process.env.BACKEND_API_BASE_URL || clientApiBaseUrl || "http://localhost:8080";

export const SESSION_CHANGE_STORAGE_KEY = "aidlink.session-change";

export class ApiError extends Error {
  constructor(
    message: string,
    readonly status: number,
    readonly code?: string,
  ) {
    super(message);
  }
}

export async function parseApiResponse<T>(response: Response): Promise<T> {
  if (!response.ok) {
    const body = (await response.json().catch(() => null)) as { message?: unknown; code?: unknown } | null;
    throw new ApiError(
      typeof body?.message === "string" ? body.message : `API 요청에 실패했습니다. (${response.status})`,
      response.status,
      typeof body?.code === "string" ? body.code : undefined,
    );
  }
  if (response.status === 204) return undefined as T;
  return (await response.json()) as T;
}

type CsrfResponse = { token: string; headerName: string };

async function csrfHeaders(): Promise<Record<string, string>> {
  const response = await fetch(`${clientApiBaseUrl}/api/v1/auth/csrf`, {
    credentials: "include",
  });
  const csrf = await parseApiResponse<CsrfResponse>(response);
  return { [csrf.headerName]: csrf.token };
}

export async function apiFetch<T>(
  path: string,
  init: RequestInit = {},
): Promise<T> {
  const method = (init.method ?? "GET").toUpperCase();
  const mutating = !["GET", "HEAD", "OPTIONS"].includes(method);
  const headers = new Headers(init.headers);

  // These two entry points are exempt in the backend SecurityFilterChain.
  if (mutating && path !== "/api/v1/auth/login" && path !== "/api/v1/auth/register") {
    const csrf = await csrfHeaders();
    Object.entries(csrf).forEach(([name, value]) => headers.set(name, value));
  }

  const response = await fetch(`${clientApiBaseUrl}${path}`, {
    ...init,
    headers,
    credentials: "include",
  });
  const result = await parseApiResponse<T>(response);
  if (method === "POST" && typeof window !== "undefined" &&
      ["/api/v1/auth/login", "/api/v1/auth/logout", "/api/v1/me/withdrawal"].includes(path)) {
    try {
      window.localStorage.setItem(SESSION_CHANGE_STORAGE_KEY, String(Math.random()));
    } catch {
      // Authentication still works when browser storage is unavailable.
    }
  }
  return result;
}

