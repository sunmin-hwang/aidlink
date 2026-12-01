"use client";

import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { apiFetch, ApiError } from "../../../lib/api";

export default function ResetPasswordPage() {
  const token = useRef("");
  const [hasToken, setHasToken] = useState<boolean | null>(null);
  const [password, setPassword] = useState("");
  const [confirmation, setConfirmation] = useState("");
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);
  const [error, setError] = useState("");
  const completed = useRef<HTMLHeadingElement>(null);

  useEffect(() => {
    const candidate = new URLSearchParams(window.location.hash.slice(1)).get("token") ?? "";
    if (candidate) {
      token.current = /^[a-f0-9]{64}$/.test(candidate) ? candidate : "";
      window.history.replaceState(null, "", window.location.pathname);
    }
    setHasToken(!!token.current);
  }, []);
  useEffect(() => { if (done) completed.current?.focus(); }, [done]);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (password !== confirmation) { setError("새 비밀번호가 서로 일치하지 않습니다."); return; }
    if (new TextEncoder().encode(password).length > 72) { setError("비밀번호는 UTF-8 기준 72바이트 이내로 입력해 주세요."); return; }
    setBusy(true);
    setError("");
    try {
      await apiFetch<void>("/api/v1/auth/password-reset/confirm", {
        method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ token: token.current, password }),
      });
      token.current = "";
      setDone(true);
    } catch (caught) {
      setError(caught instanceof ApiError ? caught.message : "비밀번호를 변경하지 못했습니다. 잠시 후 다시 시도해 주세요.");
    } finally { setPassword(""); setConfirmation(""); setBusy(false); }
  }
  return <main className="auth-page"><div className="shell recovery-shell">
    <section className="auth-card" aria-labelledby="reset-title">
      <div className="auth-card-heading"><span>ACCOUNT RECOVERY</span>
        <h1 id="reset-title" ref={completed} tabIndex={-1}>{done ? "비밀번호를 변경했어요" : "새 비밀번호 설정"}</h1>
        <p>{done ? "기존 로그인 세션이 모두 종료되었습니다. 새 비밀번호로 직접 로그인해 주세요." : "8자 이상으로 설정하세요. 변경하면 기존 로그인 세션이 모두 종료됩니다."}</p>
      </div>
      {!done && hasToken && <form onSubmit={submit}>
        <label htmlFor="reset-password">새 비밀번호</label>
        <input id="reset-password" type="password" required minLength={8} maxLength={72} autoComplete="new-password"
          disabled={busy} value={password} onChange={(event) => setPassword(event.target.value)} />
        <label htmlFor="reset-confirmation">새 비밀번호 확인</label>
        <input id="reset-confirmation" type="password" required minLength={8} maxLength={72} autoComplete="new-password"
          disabled={busy} value={confirmation} onChange={(event) => setConfirmation(event.target.value)} />
        {error && <p role="alert" className="error">{error}</p>}
        <button className="primary auth-submit" disabled={busy} type="submit">{busy ? "변경 중…" : "비밀번호 변경"}</button>
      </form>}
      {!done && hasToken === false && <p role="alert">재설정 링크가 없거나 올바르지 않습니다. 메일의 링크를 다시 열거나 새 링크를 요청해 주세요.</p>}
      {!done && <p><Link href="/auth/forgot-password" className="mode-toggle">재설정 링크 다시 요청</Link></p>}
      {done && <p>탈퇴를 요청한 계정은 자동 복구되지 않습니다. <Link href="/auth/recover">탈퇴 취소 및 복구</Link>에서 별도로 복구해 주세요.</p>}
      <p><Link href="/auth" className="mode-toggle">{done ? "로그인하러 가기" : "로그인으로 돌아가기"}</Link></p>
    </section>
  </div></main>;
}
