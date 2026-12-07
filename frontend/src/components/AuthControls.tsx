"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { apiFetch, SESSION_CHANGE_STORAGE_KEY } from "../lib/api";

type Session = { authenticated: boolean; roles: string[] };

export function useHeaderSession() {
  const [session, setSession] = useState<Session | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    const clearSession = () => {
      controller.abort();
      setSession({ authenticated: false, roles: [] });
    };
    const reloadOnSessionChange = (event: StorageEvent) => {
      if (event.key === SESSION_CHANGE_STORAGE_KEY) window.location.reload();
    };
    const reloadRestoredPage = (event: PageTransitionEvent) => {
      if (event.persisted) window.location.reload();
    };
    window.addEventListener("aidlink:session-ended", clearSession);
    window.addEventListener("storage", reloadOnSessionChange);
    window.addEventListener("pageshow", reloadRestoredPage);
    apiFetch<Session>("/api/v1/auth/me", { signal: controller.signal, cache: "no-store" })
      .then(value => { if (!controller.signal.aborted) setSession(value); })
      .catch(() => { if (!controller.signal.aborted) clearSession(); });
    return () => {
      controller.abort();
      window.removeEventListener("aidlink:session-ended", clearSession);
      window.removeEventListener("storage", reloadOnSessionChange);
      window.removeEventListener("pageshow", reloadRestoredPage);
    };
  }, []);

  return session;
}

export function AuthControls({ session, onNavigate }: { session: Session | null; onNavigate?: () => void }) {
  async function logout() {
    await apiFetch<void>("/api/v1/auth/logout", { method: "POST" });
    window.location.href = "/";
  }

  if (!session) return <span className="auth-loading">확인 중</span>;
  if (!session.authenticated) return <Link className="auth-link" href="/auth?next=/policies" onNavigate={onNavigate}>로그인</Link>;

  return (
    <div className="auth-controls">
      {session.roles.includes("ROLE_ADMIN") && <Link className="admin-link" href="/admin" onNavigate={onNavigate}>관리</Link>}
      <Link className="account-link" href="/profile" onNavigate={onNavigate}>내 프로필</Link>
      <button type="button" onClick={logout}>로그아웃</button>
    </div>
  );
}
