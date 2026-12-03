"use client";

import Link from "next/link";
import { useCallback, useEffect, useRef, useState } from "react";
import { apiFetch, ApiError } from "../lib/api";

type Status = "loading" | "ready" | "session" | "error";

export function BookmarkButton({ policyId }: { policyId: number }) {
  const [bookmarked, setBookmarked] = useState(false);
  const [status, setStatus] = useState<Status>("loading");
  const [loading, setLoading] = useState(false);
  const requestSequence = useRef(0);
  const mutating = useRef(false);

  const loadStatus = useCallback(async () => {
    const requestId = ++requestSequence.current;
    setStatus("loading");
    try {
      const session = await apiFetch<{ authenticated: boolean }>("/api/v1/auth/me");
      if (requestSequence.current !== requestId) return;
      if (!session.authenticated) { setStatus("session"); return; }
      const saved = await apiFetch<{ bookmarked: boolean }>(`/api/v1/me/bookmarks/${policyId}`);
      if (requestSequence.current !== requestId) return;
      setBookmarked(saved.bookmarked);
      setStatus("ready");
    } catch (error) {
      if (requestSequence.current !== requestId) return;
      setStatus(error instanceof ApiError && error.status === 401 ? "session" : "error");
    }
  }, [policyId]);

  useEffect(() => {
    void loadStatus();
    return () => { requestSequence.current++; };
  }, [loadStatus]);

  async function toggle() {
    if (status !== "ready" || mutating.current) return;
    mutating.current = true;
    setLoading(true);
    const requestId = requestSequence.current;
    try {
      await apiFetch<void>(`/api/v1/me/bookmarks/${policyId}`, {
        method: bookmarked ? "DELETE" : "POST",
      });
      if (requestSequence.current === requestId) setBookmarked(!bookmarked);
    } catch (error) {
      if (requestSequence.current === requestId) {
        setStatus(error instanceof ApiError && error.status === 401 ? "session" : "error");
      }
    } finally {
      mutating.current = false;
      setLoading(false);
    }
  }

  if (status === "session") return <Link className="secondary-link" href={`/auth?next=${encodeURIComponent(`/policies/${policyId}`)}`}>로그인 후 저장</Link>;
  if (status === "error") return (
    <div className="bookmark-feedback">
      <span role="alert">저장 상태를 확인하지 못했습니다.</span>
      <button className="bookmark-button" type="button" onClick={() => void loadStatus()}>다시 확인</button>
    </div>
  );
  return <button className="bookmark-button" type="button" aria-pressed={bookmarked} disabled={status !== "ready" || loading} onClick={toggle}>{status === "loading" ? "저장 상태 확인 중…" : loading ? "처리 중…" : bookmarked ? "저장됨 ✓" : "정책 저장"}</button>;
}
