import Link from "next/link";
import type { FormEvent, Ref } from "react";

export type EmailChangeCardProps = {
  stage: 1 | 2 | 3 | 4; currentEmail: string; password: string; email: string; code: string;
  sentEmail: string; expiresAt: string; busy: boolean; remaining: number; error: string; notice: string;
  headingRef?: Ref<HTMLHeadingElement>; passwordRef?: Ref<HTMLInputElement>; emailRef?: Ref<HTMLInputElement>; codeRef?: Ref<HTMLInputElement>;
  onPassword: (value: string) => void; onEmail: (value: string) => void; onCode: (value: string) => void;
  onReauthenticate: (event: FormEvent<HTMLFormElement>) => void; onRequest: (event: FormEvent<HTMLFormElement>) => void;
  onConfirm: (event: FormEvent<HTMLFormElement>) => void; onResend: () => void; onEditEmail: () => void; onRestart: () => void; onReload: () => void;
};

export function EmailChangeCard(p: EmailChangeCardProps) {
  const done = p.stage === 4;
  const expires = new Date(p.expiresAt);
  const expiry = p.expiresAt && Number.isFinite(expires.getTime()) ? expires.toLocaleTimeString("ko-KR", { timeZone: "Asia/Seoul", hour: "2-digit", minute: "2-digit" }) : "";
  const title = ["현재 비밀번호 확인", "새 이메일 입력", "인증번호 확인", "이메일을 변경했어요"][p.stage - 1];
  const descriptions = ["안전한 변경을 위해 현재 비밀번호를 확인해 주세요.", "앞으로 로그인할 때 사용할 이메일을 입력해 주세요.", "새 이메일로 받은 숫자 6자리를 입력해 주세요.", "새 이메일과 기존 비밀번호로 다시 로그인해 주세요."];
  return <main className="page-shell shell email-settings">
    <div className="email-settings-intro"><span className="eyebrow">ACCOUNT SETTINGS</span><p>로그인 이메일 변경</p></div>
    <section className="auth-card recovery-card email-change-card" aria-labelledby="email-change-title">
      <ol className="email-change-steps" aria-label="이메일 변경 진행">
        {["본인 확인", "새 이메일", "인증번호", "완료"].map((label, index) => <li key={label} aria-current={index + 1 === p.stage ? "step" : undefined}
          className={index + 1 < p.stage ? "is-complete" : index + 1 === p.stage ? "is-current" : ""}>
          <span aria-hidden="true">{index + 1 < p.stage ? "✓" : `0${index + 1}`}</span>{label}</li>)}
      </ol>
      <div className="auth-card-heading"><h1 id="email-change-title" ref={p.headingRef} tabIndex={-1}>{title}</h1><p>{descriptions[p.stage - 1]}</p></div>
      {!done && <div className="email-current"><span>현재 로그인 이메일</span><strong>{p.currentEmail || "확인 중…"}</strong></div>}
      {p.notice && !done && <p className="email-change-notice" role="status">{p.notice}</p>}
      {p.error && <div className="email-change-error"><p id="email-change-error" className="error" role="alert">{p.error}</p>
        {!p.currentEmail && !done && <button type="button" className="recovery-secondary" disabled={p.busy} onClick={p.onReload}>계정 정보 다시 불러오기</button>}</div>}
      {p.stage === 1 && <form onSubmit={p.onReauthenticate} aria-busy={p.busy}>
        <div className="recovery-field"><label htmlFor="email-change-password">현재 비밀번호</label>
          <input id="email-change-password" ref={p.passwordRef} type="password" required maxLength={72} autoComplete="current-password"
            aria-describedby={p.error ? "email-change-error" : undefined} value={p.password} disabled={p.busy || !p.currentEmail} onChange={e => p.onPassword(e.target.value)} /></div>
        <button type="submit" className="primary auth-submit" disabled={p.busy || !p.currentEmail}><span>{p.busy ? "확인 중…" : "비밀번호 확인"}</span><span aria-hidden="true">→</span></button>
        <p className="recovery-caption">새 이메일 인증을 마치기 전까지 현재 주소가 유지됩니다.</p>
      </form>}
      {p.stage === 2 && <form onSubmit={p.onRequest} aria-busy={p.busy}>
        <div className="recovery-field"><label htmlFor="email-change-address">새 이메일</label>
          <input id="email-change-address" ref={p.emailRef} type="email" required maxLength={320} autoComplete="email" autoCapitalize="none" spellCheck={false}
            placeholder="name@example.com" aria-describedby={p.error ? "email-change-error" : undefined} value={p.email} disabled={p.busy} onChange={e => p.onEmail(e.target.value)} /></div>
        <button type="submit" className="primary auth-submit" disabled={p.busy || p.remaining > 0}><span>{p.busy ? "요청 중…" : p.remaining > 0 ? `다시 요청까지 ${p.remaining}초` : "인증번호 받기"}</span><span aria-hidden="true">→</span></button>
        <p className="recovery-caption">본인 확인 후 15분 안에 변경을 완료해 주세요.</p>
        <button type="button" className="recovery-secondary" disabled={p.busy} onClick={p.onRestart}>현재 비밀번호 다시 확인</button>
      </form>}
      {p.stage === 3 && <form onSubmit={p.onConfirm} aria-busy={p.busy}>
        <div className="email-destination"><span>인증번호를 보낸 이메일</span><strong>{p.sentEmail}</strong>
          <button type="button" className="email-edit" disabled={p.busy} onClick={p.onEditEmail}>다른 이메일 입력</button></div>
        <div className="recovery-field"><label htmlFor="email-change-code">인증번호 6자리</label>
          <input id="email-change-code" ref={p.codeRef} className="email-change-code" type="text" required inputMode="numeric" pattern="[0-9]{6}" maxLength={6} autoComplete="one-time-code" spellCheck={false}
            aria-describedby={[expiry && "email-code-expiry", p.error && "email-change-error"].filter(Boolean).join(" ") || undefined}
            value={p.code} disabled={p.busy} onChange={e => p.onCode(e.target.value)} />
          {expiry && <p id="email-code-expiry" className="recovery-caption">{expiry}까지 입력해 주세요. (한국 시간)</p>}</div>
        <button type="button" className="recovery-secondary" disabled={p.busy || p.remaining > 0} onClick={p.onResend}>{p.remaining > 0 ? `인증번호 다시 받기 · ${p.remaining}초 후` : "인증번호 다시 받기"}</button>
        <div className="email-change-warning"><strong>변경 전에 확인해 주세요.</strong><p>변경하면 모든 로그인 세션이 종료되고, 이전 이메일로 예약된 미발송 브리핑은 취소됩니다.</p></div>
        <button type="submit" className="primary auth-submit" disabled={p.busy || p.code.length !== 6}><span>{p.busy ? "변경 중…" : "이메일 변경 확정"}</span><span aria-hidden="true">→</span></button>
        <button type="button" className="email-edit" disabled={p.busy} onClick={p.onRestart}>현재 비밀번호 다시 확인</button>
      </form>}
      {done && <div className="email-change-complete">
        <div className="recovery-symbol" aria-hidden="true"><svg viewBox="0 0 32 32" fill="none"><path d="m7 16 6 6L26 9" /></svg></div>
        <div className="recovery-message" role="status"><strong>로그인 이메일 변경이 완료됐어요.</strong><p>기존 로그인 세션이 모두 종료되었습니다. 이전 이메일로 변경 알림을 보냅니다.</p></div>
        <Link className="primary auth-submit" href="/auth"><span>로그인하러 가기</span><span aria-hidden="true">→</span></Link>
      </div>}
      {!done && <div className="recovery-footer"><Link href="/profile">← 내 프로필로 돌아가기</Link></div>}
    </section>
  </main>;
}
