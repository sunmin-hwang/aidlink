"use client";

import Link from "next/link";
import { useState } from "react";
import { apiFetch, ApiError } from "../../../lib/api";

export default function ForgotPasswordPage() {
  const [email, setEmail] = useState("");
  const [busy, setBusy] = useState(false);
  const [sent, setSent] = useState(false);
  const [error, setError] = useState("");
  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setBusy(true);
    setError("");
    try {
      await apiFetch<void>("/api/v1/auth/password-reset/request", {
        method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ email }),
      });
      setEmail("");
      setSent(true);
    } catch (caught) {
      setError(caught instanceof ApiError ? caught.message : "요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.");
    } finally { setBusy(false); }
  }
  return <main className="auth-page"><div className="shell recovery-shell">
    <section className="auth-card" aria-labelledby="recovery-title">
      <div className="auth-card-heading"><span>ACCOUNT RECOVERY</span><h1 id="recovery-title">비밀번호 찾기</h1>
        <p>가입한 이메일로 비밀번호 재설정 링크를 요청하세요.</p></div>
      {sent && <p role="status">가입된 이메일이라면 재설정 링크를 보내드립니다. 메일함과 스팸함을 확인해 주세요. 링크는 15분 동안 유효합니다. 메일이 오지 않으면 1분 뒤 다시 요청해 주세요.</p>}
      <form onSubmit={submit}>
        <label htmlFor="recovery-email">가입 이메일</label>
        <input id="recovery-email" required type="email" maxLength={320} autoComplete="email" value={email}
          disabled={busy} onChange={(event) => setEmail(event.target.value)} />
        {error && <p role="alert" className="error">{error}</p>}
        <button className="primary auth-submit" disabled={busy} type="submit">{busy ? "요청 중…" : "재설정 링크 요청"}</button>
      </form>
      <p><Link href="/auth" className="mode-toggle">로그인으로 돌아가기</Link></p>
    </section>
  </div></main>;
}
