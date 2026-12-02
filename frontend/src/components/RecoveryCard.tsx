import Link from "next/link";
import type { ReactNode, Ref } from "react";

export function RecoveryCard({ title, description, step, headingRef, showLoginLink = true, children }: {
  title: string; description: string; step: 1 | 2 | 3; headingRef?: Ref<HTMLHeadingElement>; showLoginLink?: boolean; children: ReactNode;
}) {
  return <main className="auth-page"><div className="shell recovery-shell recovery-redesign">
    <div className="recovery-intro"><span>ACCOUNT RECOVERY</span><p>내 정책 탐색을 다시 이어가세요.</p></div>
    <section className="auth-card recovery-card" aria-labelledby="recovery-title">
      <ol className="recovery-steps" aria-label="비밀번호 재설정 진행">
        {["링크 요청", "비밀번호 설정", "완료"].map((label, index) => <li key={label}
          aria-current={index + 1 === step ? "step" : undefined} className={index + 1 < step ? "is-complete" : index + 1 === step ? "is-current" : ""}>
          <span aria-hidden="true">{index + 1 < step ? "✓" : `0${index + 1}`}</span>{label}
        </li>)}
      </ol>
      <div className="auth-card-heading"><h1 id="recovery-title" ref={headingRef} tabIndex={-1}>{title}</h1><p>{description}</p></div>
      {children}
      {showLoginLink && <div className="recovery-footer"><Link href="/auth">← 로그인으로 돌아가기</Link></div>}
    </section>
  </div></main>;
}

export function RecoveryState({ kind, children }: { kind: "mail" | "success" | "warning"; children: ReactNode }) {
  return <div className={`recovery-state recovery-state-${kind}`}>
    <div className="recovery-symbol" aria-hidden="true"><svg viewBox="0 0 32 32" fill="none">
      {kind === "mail" ? <><rect x="4" y="7" width="24" height="18" rx="3" /><path d="m5 9 11 8L27 9" /></>
        : kind === "success" ? <path d="m7 16 6 6L26 9" /> : <><path d="M16 8v10" /><circle cx="16" cy="24" r="1" /></>}
    </svg></div>{children}
  </div>;
}

export function RecoveryCompletion() {
  return <RecoveryState kind="success">
    <div role="status" className="recovery-message"><strong>비밀번호 변경이 완료됐어요.</strong><p>기존 로그인 세션이 모두 종료되었습니다.</p></div>
    <Link href="/auth" className="primary auth-submit"><span>로그인하러 가기</span><span aria-hidden="true">→</span></Link>
    <p className="recovery-caption">탈퇴한 계정의 복구가 필요하다면 <Link href="/auth/recover">탈퇴 취소 및 복구</Link>를 진행해 주세요.</p>
  </RecoveryState>;
}
