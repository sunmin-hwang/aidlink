import type { NextRequest } from "next/server";
import { NextResponse } from "next/server";

type Session = {
  authenticated: boolean;
  roles: string[];
};

const anonymousSession: Session = { authenticated: false, roles: [] };

const backendApiBaseUrl =
  process.env.BACKEND_API_BASE_URL ||
  process.env.NEXT_PUBLIC_API_BASE_URL ||
  "http://localhost:8080";

async function readSession(request: NextRequest): Promise<Session | null> {
  if (!request.cookies.has("JSESSIONID")) return anonymousSession;
  const cookie = request.headers.get("cookie") ?? "";

  try {
    const response = await fetch(`${backendApiBaseUrl}/api/v1/auth/me`, {
      cache: "no-store",
      headers: { cookie },
      signal: AbortSignal.timeout(3000),
    });
    if (response.status === 401 || response.status === 403) return anonymousSession;
    if (!response.ok) return null;

    const session = (await response.json()) as Partial<Session> | null;
    if (typeof session?.authenticated !== "boolean") return null;
    return {
      authenticated: session.authenticated === true,
      roles: Array.isArray(session.roles)
        ? session.roles.filter((role): role is string => typeof role === "string")
        : [],
    };
  } catch {
    return null;
  }
}

function sessionUnavailable() {
  return new NextResponse(`<!doctype html>
    <html lang="ko">
      <meta charset="utf-8">
      <meta name="viewport" content="width=device-width, initial-scale=1">
      <title>로그인 상태 확인 지연 | AIDLINK</title>
      <main>
        <h1>로그인 상태를 확인할 수 없습니다.</h1>
        <p>잠시 뒤 다시 시도해 주세요.</p>
        <a href="">다시 시도</a>
      </main>
    </html>`, { status: 503, headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" } });
}

export async function proxy(request: NextRequest) {
  const session = await readSession(request);
  if (!session) return sessionUnavailable();

  const requestedPath = `${request.nextUrl.pathname}${request.nextUrl.search}`;

  if (!session.authenticated) {
    const loginUrl = new URL("/auth", request.url);
    loginUrl.searchParams.set(
      "next",
      request.nextUrl.pathname.startsWith("/dashboard") ? "/policies" : requestedPath,
    );
    return NextResponse.redirect(loginUrl);
  }

  if (
    request.nextUrl.pathname.startsWith("/admin")
    && !session.roles.includes("ROLE_ADMIN")
  ) {
    return NextResponse.redirect(new URL("/policies", request.url));
  }

  if (request.nextUrl.pathname.startsWith("/dashboard")) {
    return NextResponse.redirect(new URL("/policies", request.url));
  }

  return NextResponse.next();
}

export const config = {
  matcher: [
    "/dashboard/:path*",
    "/policies/:path*",
    "/bookmarks/:path*",
    "/profile/:path*",
    "/analysis/:path*",
    "/briefings/:path*",
    "/simulation/:path*",
    "/admin/:path*",
  ],
};
