"use client";

import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { apiFetch, ApiError } from "../../../lib/api";
import { RecoveryCard, RecoveryState, RecoveryCompletion } from "../../../components/RecoveryCard";
import { passwordResetIssue } from "../../../lib/password-reset-display";

export default function ResetPasswordPage() {
  const token = useRef("");
  const [hasToken, setHasToken] = useState<boolean | null>(null);
  const [password, setPassword] = useState("");
  const [confirmation, setConfirmation] = useState("");
  const [visible, setVisible] = useState(false);
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);
  const [error, setError] = useState("");
  const [invalidField, setInvalidField] = useState<"password" | "confirmation" | null>(null);
  const heading = useRef<HTMLHeadingElement>(null);
  const passwordInput = useRef<HTMLInputElement>(null);
  const confirmationInput = useRef<HTMLInputElement>(null);
  useEffect(() => {
    const candidate = new URLSearchParams(window.location.hash.slice(1)).get("token") ?? "";
    if (candidate) {
      token.current = /^[a-f0-9]{64}$/.test(candidate) ? candidate : "";
      window.history.replaceState(null, "", window.location.pathname);
    }
    setHasToken(!!token.current);
  }, []);
  useEffect(() => { if (done) heading.current?.focus(); }, [done]);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    const issue = passwordResetIssue(password, confirmation);
    if (issue) {
      setError(issue.message); setInvalidField(issue.field);
      (issue.field === "password" ? passwordInput : confirmationInput).current?.focus();
      return;
    }
    setBusy(true); setError(""); setInvalidField(null);
    try {
      await apiFetch<void>("/api/v1/auth/password-reset/confirm", {
        method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ token: token.current, password }),
      });
      token.current = ""; setDone(true);
    } catch (caught) {
      setError(caught instanceof ApiError ? caught.message : "비밀번호를 변경하지 못했습니다. 잠시 후 다시 시도해 주세요.");
    } finally { setPassword(""); setConfirmation(""); setBusy(false); }
  }
  const missing = hasToken === false;
  return <RecoveryCard step={done ? 3 : missing ? 1 : 2} headingRef={heading} showLoginLink={!done}
    title={done ? "비밀번호를 변경했어요" : missing ? "링크를 다시 확인해 주세요" : "새 비밀번호 설정"}
    description={done ? "새 비밀번호로 다시 로그인해 주세요." : missing ? "메일의 재설정 링크를 다시 열거나 새 링크를 요청해 주세요." : "앞으로 사용할 비밀번호를 입력해 주세요."}>
    {done ? <RecoveryCompletion /> : missing ? <RecoveryState kind="warning">
      <p role="alert" className="recovery-message">재설정 링크가 없거나 올바르지 않습니다.</p>
      <Link href="/auth/forgot-password" className="primary auth-submit"><span>새 링크 요청하기</span><span aria-hidden="true">→</span></Link>
    </RecoveryState> : hasToken === null ? <p role="status" className="recovery-loading">재설정 화면을 준비하고 있어요.</p> : <form onSubmit={submit} aria-busy={busy}>
      <div className="recovery-field"><div className="recovery-field-heading"><label htmlFor="reset-password">새 비밀번호</label>
        <button type="button" className="recovery-visibility" aria-pressed={visible} aria-controls="reset-password reset-confirmation" disabled={busy} onClick={() => setVisible(!visible)}>{visible ? "비밀번호 숨기기" : "비밀번호 표시"}</button></div>
        <input id="reset-password" ref={passwordInput} type={visible ? "text" : "password"} required minLength={8} maxLength={72} autoComplete="new-password"
          aria-describedby={invalidField === "password" ? "reset-hint reset-error" : "reset-hint"} aria-invalid={invalidField === "password"}
          disabled={busy} value={password} onChange={(event) => { setPassword(event.target.value); setInvalidField(null); setError(""); }} />
        <p id="reset-hint" className="recovery-caption">8자 이상으로 입력해 주세요.</p></div>
      <div className="recovery-field"><label htmlFor="reset-confirmation">새 비밀번호 확인</label>
        <input id="reset-confirmation" ref={confirmationInput} type={visible ? "text" : "password"} required minLength={8} maxLength={72} autoComplete="new-password"
          aria-describedby={invalidField === "confirmation" ? "reset-error" : undefined} aria-invalid={invalidField === "confirmation"}
          disabled={busy} value={confirmation} onChange={(event) => { setConfirmation(event.target.value); setInvalidField(null); setError(""); }} /></div>
      {error && <p id="reset-error" role="alert" className="error">{error}</p>}
      <button className="primary auth-submit" disabled={busy} type="submit"><span>{busy ? "변경 중…" : "비밀번호 변경"}</span><span aria-hidden="true">→</span></button>
      <p className="recovery-caption">변경하면 기존 로그인 세션이 모두 종료됩니다.</p>
      <Link href="/auth/forgot-password" className="recovery-secondary">재설정 링크 다시 요청</Link>
    </form>}
  </RecoveryCard>;
}
