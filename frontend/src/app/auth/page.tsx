"use client";

import { useEffect, useState } from "react";
import { apiFetch, ApiError } from "../../lib/api";
import Link from "next/link";

type Mode = "login" | "register" | "registered";

const allowedDestinations = ["/policies", "/bookmarks", "/profile", "/analysis", "/simulation", "/admin"];

function destinationAfterLogin(): string {
  const requested = new URLSearchParams(window.location.search).get("next");
  if (!requested) return "/policies";

  const destination = new URL(requested, window.location.origin);
  const allowed = destination.origin === window.location.origin
    && allowedDestinations.some((path) => destination.pathname === path || destination.pathname.startsWith(`${path}/`));

  return allowed
    ? `${destination.pathname}${destination.search}${destination.hash}`
    : "/policies";
}

export default function AuthPage() {
  const [mode, setMode] = useState<Mode>("login");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [passwordHovered, setPasswordHovered] = useState(false);
  const [passwordVisible, setPasswordVisible] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [code, setCode] = useState("");
  const [verificationToken, setVerificationToken] = useState("");
  const [notice, setNotice] = useState<string | null>(null);
  const [mailSent, setMailSent] = useState(false);
  const [resendSeconds, setResendSeconds] = useState(0);
  const coolingDown = resendSeconds > 0;
  const isRegistered = mode === "registered";

  useEffect(() => {
    if (isRegistered) document.getElementById("registration-complete-title")?.focus();
  }, [isRegistered]);

  useEffect(() => {
    if (!coolingDown) return;
    const timer = window.setInterval(() => setResendSeconds((seconds) => Math.max(0, seconds - 1)), 1000);
    return () => window.clearInterval(timer);
  }, [coolingDown]);

  useEffect(() => {
    apiFetch<{ authenticated: boolean }>("/api/v1/auth/me")
      .then((session) => {
        if (session.authenticated) window.location.replace(destinationAfterLogin());
      })
      .catch(() => undefined);
  }, []);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (mode === "register" && !verificationToken) return;
    setLoading(true);
    setError(null);
    try {
      if (mode === "register") {
        await apiFetch<void>("/api/v1/auth/register", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ email, password, verificationToken }),
        });
        setVerificationToken("");
        setCode("");
        setEmail("");
        setPassword("");
        setPasswordHovered(false);
        setPasswordVisible(false);
        setNotice(null);
        setMailSent(false);
        setResendSeconds(0);
        setMode("registered");
        return;
      }
      await apiFetch<{ email: string }>("/api/v1/auth/login", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ email, password }),
      });
      window.location.href = destinationAfterLogin();
    } catch (caught) {
      setPassword("");
      setPasswordHovered(false);
      setPasswordVisible(false);
      setError(caught instanceof ApiError ? caught.message : "인증 요청을 처리하지 못했습니다.");
    } finally {
      setLoading(false);
    }
  }

  async function verifyEmail(event: React.MouseEvent<HTMLButtonElement>, confirm: boolean) {
    const input = event.currentTarget.form?.querySelector<HTMLInputElement>('input[type="email"]');
    if (!input?.reportValidity()) return;
    setLoading(true);
    setError(null);
    setNotice(null);
    try {
      if (confirm) {
        const result = await apiFetch<{ verificationToken: string }>("/api/v1/auth/signup-email/confirm", {
          method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ email, code }),
        });
        setVerificationToken(result.verificationToken);
        setCode("");
        setNotice("이메일을 확인했습니다. 10분 안에 가입을 완료해 주세요.");
      } else {
        setVerificationToken("");
        setCode("");
        await apiFetch<void>("/api/v1/auth/signup-email/request", {
          method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ email }),
        });
        setMailSent(true);
        setResendSeconds(60);
        setNotice("인증 메일을 보냈습니다. 15분 안에 코드를 입력해 주세요. 재발송은 1분 뒤 가능합니다.");
      }
    } catch (caught) {
      setError(caught instanceof ApiError ? caught.message : "이메일 인증 요청을 처리하지 못했습니다.");
    } finally {
      setLoading(false);
    }
  }

  function changeMode() {
    setMode((current) => current === "login" ? "register" : "login");
    setPassword("");
    setPasswordHovered(false);
    setPasswordVisible(false);
    setError(null);
    setCode("");
    setVerificationToken("");
    setNotice(null);
    setMailSent(false);
    setResendSeconds(0);
  }

  const isLogin = mode === "login";
  const revealPassword = passwordHovered || passwordVisible;

  return (
    <main className="auth-page">
      <div className="auth-shell shell">
        <section className="auth-copy" aria-labelledby="auth-title">
          <p className="auth-eyebrow"><span aria-hidden="true"></span>AIDLINK ACCOUNT</p>
          <h1 id="auth-title">
            {isLogin ? <>내 조건에 맞는<br /><em>정책을 이어서.</em></> : <>새로운 지원을<br /><em>놓치지 않도록.</em></>}
          </h1>
          <p>
            {isLogin
              ? "저장해 둔 조건으로 정책 찾기와 맞춤 분석을 계속 이용하세요."
              : "계정을 만들고 내 조건을 저장하면 정책 탐색부터 변화 비교까지 한곳에서 이어갈 수 있어요."}
          </p>
          <ul className="auth-benefits" aria-label="계정으로 이용할 수 있는 기능">
            <li><span aria-hidden="true">✓</span> 정책 검색과 자격조건 확인</li>
            <li><span aria-hidden="true">✓</span> 내 조건을 반영한 맞춤 분석</li>
            <li><span aria-hidden="true">✓</span> 상황 변화에 따른 정책 비교</li>
          </ul>
        </section>

        {isRegistered ? <section className="auth-card auth-success" aria-labelledby="registration-complete-title">
          <div className="auth-success-content">
            <div className="auth-success-icon" aria-hidden="true">
              <svg viewBox="0 0 48 48" fill="none"><path d="m14 24 7 7 14-15" /></svg>
            </div>
            <span className="auth-success-eyebrow">WELCOME TO AIDLINK</span>
            <h2 id="registration-complete-title" tabIndex={-1}>가입이 완료되었어요</h2>
            <p>이제 나에게 맞는 지원정책을 찾아보세요.<br />가입한 계정으로 로그인하면 시작할 수 있어요.</p>
            <button className="primary auth-submit" type="button" onClick={() => setMode("login")}>
              <span>로그인하러 가기</span><span aria-hidden="true">→</span>
            </button>
            <span className="auth-success-note">내 조건에 맞는 정책, AIDLINK와 함께.</span>
          </div>
        </section> : <section className={`auth-card${isLogin ? "" : " auth-register"}`} key={mode} aria-label={isLogin ? "로그인 양식" : "회원가입 양식"}>
          <div className="auth-card-heading">
            <span>{isLogin ? "LOGIN" : "JOIN"}</span>
            <h2>{isLogin ? "로그인" : "계정 만들기"}</h2>
            <p>{isLogin ? "AIDLINK에서 내 정책 탐색을 이어가세요." : "이메일을 인증한 뒤 계정을 만들 수 있어요."}</p>
          </div>
          {!isLogin && <ol className="auth-steps" aria-label="가입 진행">
            <li aria-current={!verificationToken ? "step" : undefined} className={verificationToken ? "is-complete" : "is-current"}>
              <span aria-hidden="true">{verificationToken ? "✓" : "01"}</span> 이메일 확인
            </li>
            <li aria-current={verificationToken ? "step" : undefined} className={verificationToken ? "is-current" : ""}>
              <span aria-hidden="true">02</span> 계정 만들기
            </li>
          </ol>}
          <form onSubmit={submit}>
            <div className="auth-email-control">
              <label htmlFor="auth-email">이메일</label>
              <div className={isLogin ? undefined : "auth-email-row"}>
                <input id="auth-email" required disabled={loading} readOnly={!!verificationToken} type="email" maxLength={320} autoComplete="email" placeholder="name@example.com" value={email} onChange={(event) => {
                  setEmail(event.target.value); setVerificationToken(""); setCode(""); setNotice(null); setError(null); setMailSent(false);
                }} />
                {!isLogin && (verificationToken
                  ? <button className="auth-action" type="button" disabled={loading} onClick={() => {
                    setVerificationToken(""); setCode(""); setNotice(null); setMailSent(false);
                  }}>변경</button>
                  : <button className="auth-action" type="button" disabled={loading || coolingDown} onClick={(event) => verifyEmail(event, false)}>
                    {coolingDown ? `재전송 ${resendSeconds}초` : mailSent ? "다시 보내기" : "인증 요청"}
                  </button>)}
              </div>
            </div>
            {!isLogin && <>
              {!verificationToken ? <section className="auth-verification" aria-labelledby="auth-code-label">
                <div className="auth-verification-heading">
                  <label id="auth-code-label" htmlFor="auth-code">이메일 인증번호</label>
                  <span>15분 이내 입력</span>
                </div>
                <p>메일로 받은 숫자 6자리를 입력해 주세요.</p>
                <div className="auth-code-row">
                  <input id="auth-code" className="auth-code-input" value={code} maxLength={6} disabled={loading}
                    type="text" inputMode="numeric" autoComplete="one-time-code" pattern="[0-9]{6}" spellCheck={false}
                    placeholder="000000" onChange={(event) => setCode(event.target.value.replace(/[^0-9]/g, "").slice(0, 6))} />
                  <button className="auth-action auth-confirm" type="button" disabled={loading || code.length !== 6} onClick={(event) => verifyEmail(event, true)}>확인</button>
                </div>
                {notice && <p className="auth-verification-note" role="status">{notice}</p>}
              </section> : <div className="auth-verified" role="status">
                <span className="auth-verified-icon" aria-hidden="true">✓</span>
                <div><strong>이메일 인증 완료</strong><p>10분 안에 아래 정보를 입력해 가입을 마쳐 주세요.</p></div>
              </div>}
            </>}
            {(isLogin || verificationToken) && <div className="auth-password-control">
              <label htmlFor="auth-password">비밀번호</label>
              <span className="password-field">
                <input
                  id="auth-password"
                  required
                  minLength={isLogin ? undefined : 8}
                  type={revealPassword ? "text" : "password"}
                  autoComplete={isLogin ? "current-password" : "new-password"}
                  placeholder="비밀번호를 입력해주세요"
                  value={password}
                  onChange={(event) => setPassword(event.target.value)}
                />
                <button
                  className="password-visibility"
                  type="button"
                  aria-label={revealPassword ? "비밀번호 숨기기" : "비밀번호 보기"}
                  aria-pressed={passwordVisible}
                  onPointerEnter={(event) => {
                    if (event.pointerType === "mouse") setPasswordHovered(true);
                  }}
                  onPointerLeave={() => setPasswordHovered(false)}
                  onClick={() => setPasswordVisible((current) => !current)}
                >
                  {revealPassword ? (
                    <svg viewBox="0 0 24 24" aria-hidden="true">
                      <path d="M2.5 12s3.5-6 9.5-6 9.5 6 9.5 6-3.5 6-9.5 6-9.5-6-9.5-6Z" />
                      <circle cx="12" cy="12" r="2.75" />
                    </svg>
                  ) : (
                    <svg viewBox="0 0 24 24" aria-hidden="true">
                      <path d="M3 3l18 18" />
                      <path d="M10.6 6.15A9.74 9.74 0 0 1 12 6c6 0 9.5 6 9.5 6a15.5 15.5 0 0 1-2.1 2.8M6.25 7.35C3.8 9.2 2.5 12 2.5 12s3.5 6 9.5 6a9.8 9.8 0 0 0 3.25-.55M9.9 9.9a3 3 0 0 0 4.2 4.2" />
                    </svg>
                  )}
                </button>
              </span>
            </div>}
            {error && <p className="error" role="alert">{error}</p>}
            <button className="primary auth-submit" disabled={loading || (!isLogin && !verificationToken)} type="submit">
              <span>{loading ? "처리 중…" : isLogin ? "로그인" : "가입 완료하기"}</span>
              {!loading && <span aria-hidden="true">→</span>}
            </button>
          </form>
          {isLogin && <p><Link className="mode-toggle" href="/auth/forgot-password">비밀번호 찾기</Link></p>}
          <p><Link className="mode-toggle" href="/auth/recover">탈퇴 취소 및 복구</Link></p>
          <div className="auth-mode-row">
            <span>{isLogin ? "AIDLINK가 처음인가요?" : "이미 계정이 있나요?"}</span>
            <button className="mode-toggle" disabled={loading} type="button" onClick={changeMode}>
              {isLogin ? "계정 만들기" : "로그인하기"} <span aria-hidden="true">↗</span>
            </button>
          </div>
        </section>}
      </div>
    </main>
  );
}
