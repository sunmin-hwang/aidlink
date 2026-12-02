"use client";

import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { apiFetch, ApiError } from "../../../lib/api";
import { RecoveryCard, RecoveryState } from "../../../components/RecoveryCard";

export default function ForgotPasswordPage() {
  const [email, setEmail] = useState("");
  const [busy, setBusy] = useState(false);
  const [sent, setSent] = useState(false);
  const [error, setError] = useState("");
  const heading = useRef<HTMLHeadingElement>(null);
  const emailInput = useRef<HTMLInputElement>(null);
  const submitted = useRef(false);
  useEffect(() => {
    if (sent) heading.current?.focus();
    else if (submitted.current) emailInput.current?.focus();
  }, [sent]);
  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    setBusy(true);
    setError("");
    try {
      await apiFetch<void>("/api/v1/auth/password-reset/request", {
        method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ email }),
      });
      setEmail("");
      submitted.current = true;
      setSent(true);
    } catch (caught) {
      setError(caught instanceof ApiError ? caught.message : "요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.");
    } finally { setBusy(false); }
  }
  return <RecoveryCard step={1} headingRef={heading} showLoginLink={!sent} title={sent ? "메일함을 확인해 주세요" : "비밀번호를 잊으셨나요?"}
    description={sent ? "가입된 이메일이라면 재설정 링크를 보내드립니다." : "가입한 이메일로 비밀번호 재설정 링크를 보내드립니다."}>
    {sent ? <RecoveryState kind="mail">
      <div role="status" className="recovery-message"><strong>메일의 링크를 열어 주세요.</strong><p>링크는 15분 동안 사용할 수 있어요.</p></div>
      <div className="recovery-help"><strong>메일이 보이지 않나요?</strong><p>스팸함을 확인하고, 메일이 오지 않으면 1분 뒤 다시 요청해 주세요.</p></div>
      <Link href="/auth" className="primary auth-submit"><span>로그인으로 돌아가기</span><span aria-hidden="true">→</span></Link>
      <button type="button" className="recovery-secondary" onClick={() => { setError(""); setSent(false); }}>이메일 다시 입력</button>
    </RecoveryState> : <form onSubmit={submit} aria-busy={busy}>
      <div className="recovery-field"><label htmlFor="recovery-email">가입 이메일</label>
        <input id="recovery-email" ref={emailInput} required type="email" maxLength={320} autoComplete="email" autoCapitalize="none" spellCheck={false}
          placeholder="name@example.com" value={email} disabled={busy} aria-describedby={error ? "recovery-error" : undefined}
          onChange={(event) => setEmail(event.target.value)} /></div>
      {error && <p id="recovery-error" role="alert" className="error">{error}</p>}
      <button className="primary auth-submit" disabled={busy} type="submit"><span>{busy ? "요청 중…" : "재설정 링크 받기"}</span><span aria-hidden="true">→</span></button>
      <p className="recovery-caption">메일에 있는 링크에서 새 비밀번호를 설정할 수 있어요.</p>
    </form>}
  </RecoveryCard>;
}
