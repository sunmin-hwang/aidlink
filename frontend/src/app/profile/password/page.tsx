"use client";

import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import type { FormEvent } from "react";
import { apiFetch, ApiError } from "../../../lib/api";
import { passwordResetIssue } from "../../../lib/password-reset-display";

export default function ChangePasswordPage() {
  const [ready, setReady] = useState(false);
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);
  const [error, setError] = useState("");
  const heading = useRef<HTMLHeadingElement>(null);
  const currentPassword = useRef<HTMLInputElement>(null);
  const newPassword = useRef<HTMLInputElement>(null);
  const confirmation = useRef<HTMLInputElement>(null);

  useEffect(() => {
    const controller = new AbortController();
    apiFetch<{ authenticated: boolean }>("/api/v1/auth/me", { signal: controller.signal, cache: "no-store" })
      .then(session => {
        if (controller.signal.aborted) return;
        if (session.authenticated) setReady(true);
        else window.location.replace("/auth?next=/profile/password");
      })
      .catch(() => {
        if (!controller.signal.aborted) setError("로그인 상태를 확인하지 못했습니다. 새로고침한 뒤 다시 시도해 주세요.");
      });
    return () => controller.abort();
  }, []);

  useEffect(() => {
    if (!done) return;
    heading.current?.focus({ preventScroll: true });
    window.scrollTo({ top: 0, behavior: "instant" });
  }, [done]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!ready || busy) return;

    const form = new FormData(event.currentTarget);
    const password = String(form.get("newPassword"));
    const issue = passwordResetIssue(password, String(form.get("confirmation")));
    if (issue) {
      setError(issue.message);
      (issue.field === "password" ? newPassword : confirmation).current?.focus();
      return;
    }

    setBusy(true);
    setError("");
    try {
      await apiFetch<void>("/api/v1/me/password-change", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          email: String(form.get("email")).trim(),
          currentPassword: form.get("currentPassword"),
          newPassword: password,
        }),
      });
      window.dispatchEvent(new Event("aidlink:session-ended"));
      setDone(true);
    } catch (caught) {
      if (caught instanceof ApiError && caught.status === 401) {
        window.location.replace("/auth?next=/profile/password");
      } else {
        setError(caught instanceof ApiError ? caught.message : "비밀번호를 변경하지 못했습니다. 잠시 후 다시 시도해 주세요.");
      }
    } finally {
      for (const input of [currentPassword, newPassword, confirmation]) {
        if (input.current) input.current.value = "";
      }
      setBusy(false);
    }
  }

  return <main className="page-shell shell narrow-page">
    <section className="form-section email-change-panel" aria-labelledby="password-change-title">
      <header className="page-heading">
        <h1 id="password-change-title" ref={heading} tabIndex={-1}>
          {done ? "비밀번호를 변경했어요" : "비밀번호 변경"}
        </h1>
        <p>{done ? "모든 로그인 세션이 종료됐어요. 새 비밀번호로 다시 로그인해 주세요." : "가입 이메일과 현재 비밀번호를 입력해 주세요."}</p>
      </header>
      {done ? <Link className="primary-link" href="/auth">로그인하러 가기</Link> : <>
        {!ready && !error && <p role="status">로그인 상태를 확인 중입니다.</p>}
        {ready && <form method="post" onSubmit={submit} aria-busy={busy}>
          <div className="recovery-field">
            <label htmlFor="change-email">가입 이메일</label>
            <input id="change-email" name="email" type="email" autoComplete="username" maxLength={320} required disabled={busy} />
          </div>
          <div className="recovery-field">
            <label htmlFor="change-current-password">현재 비밀번호</label>
            <input id="change-current-password" name="currentPassword" ref={currentPassword} type="password"
              autoComplete="current-password" maxLength={72} required disabled={busy} />
          </div>
          <div className="recovery-field">
            <label htmlFor="change-new-password">새 비밀번호</label>
            <input id="change-new-password" name="newPassword" ref={newPassword} type="password"
              autoComplete="new-password" minLength={8} maxLength={72} aria-describedby="change-password-hint" required disabled={busy} />
            <p id="change-password-hint" className="recovery-caption">8자 이상으로 입력해 주세요.</p>
          </div>
          <div className="recovery-field">
            <label htmlFor="change-confirmation">새 비밀번호 확인</label>
            <input id="change-confirmation" name="confirmation" ref={confirmation} type="password"
              autoComplete="new-password" minLength={8} maxLength={72} required disabled={busy} />
          </div>
          <p className="recovery-caption">변경하면 모든 기기에서 다시 로그인해야 합니다.</p>
          {error && <p className="error" role="alert">{error}</p>}
          <button type="submit" className="primary" disabled={busy}>{busy ? "변경 중…" : "비밀번호 변경"}</button>
        </form>}
        {!ready && error && <p className="error" role="alert">{error}</p>}
        <Link href="/profile">내 프로필로 돌아가기</Link>
      </>}
    </section>
  </main>;
}
