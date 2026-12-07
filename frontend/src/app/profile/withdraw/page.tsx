"use client";

import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { apiFetch, ApiError } from "../../../lib/api";
import { LEGACY_PROFILE_STORAGE_KEY } from "../../../lib/profile-storage";

export default function WithdrawalPage() {
  const [password,setPassword]=useState("");
  const [acknowledged,setAcknowledged]=useState(false);
  const [busy,setBusy]=useState(false);
  const [deadline,setDeadline]=useState("");
  const [error,setError]=useState("");
  const completed=useRef<HTMLHeadingElement>(null);
  useEffect(()=>{if(deadline) completed.current?.focus();},[deadline]);
  async function submit(event:React.FormEvent<HTMLFormElement>) {
    event.preventDefault();setBusy(true);setError("");
    try {
      const result=await apiFetch<{deletionDueAt:string}>("/api/v1/me/withdrawal",{
        method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({password,acknowledged}),
      });
      window.localStorage.removeItem(LEGACY_PROFILE_STORAGE_KEY);
      window.dispatchEvent(new Event("aidlink:session-ended"));
      setDeadline(result.deletionDueAt);setAcknowledged(false);
    } catch(caught) {setError(caught instanceof ApiError?caught.message:"탈퇴 요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.");}
    finally {setPassword("");setBusy(false);}
  }
  return <main className="page-shell shell narrow-page"><section className="form-section email-change-panel" aria-labelledby="withdraw-title">
    <header className="page-heading">
      <h1 className="account-outcome-title" id="withdraw-title" tabIndex={-1} ref={completed}>{deadline?"탈퇴 요청을 접수했어요":"회원탈퇴"}</h1>
      <p>탈퇴를 요청하면 모든 로그인 세션과 일반 서비스 이용·예약 메일이 중단됩니다.</p>
    </header>
    {deadline?<>
      <p role="status">복구 마감: <strong>{new Date(deadline).toLocaleString("ko-KR",{timeZone:"Asia/Seoul"})} (한국 시간)</strong></p>
      <p>이 시각 전까지 본인 확인 후 탈퇴 취소를 선택하면 같은 계정과 이전 정보를 복구할 수 있습니다. 로그인만으로 복구되지 않습니다.</p>
      <div className="account-outcome-actions">
        <Link className="primary-link" href="/auth/recover">탈퇴 취소 및 복구</Link>
        <Link className="secondary-link" href="/">서비스 소개</Link>
      </div>
    </>:<>
      <ul className="withdrawal-notes">
        <li>요청 시각부터 7일(168시간) 동안 계정과 복구 대상 정보를 보관합니다. 접수 후 정확한 복구 마감 시각을 표시합니다.</li>
        <li>기한이 지나면 계정·프로필·저장 정책·분석·브리핑 등 개인정보가 최종 삭제 대상이 되며 복구할 수 없습니다.</li>
        <li>기한 이후 같은 이메일로 가입해도 이전 정보·권한을 이어받지 않는 새 계정입니다.</li>
        <li>이미 전달한 메일·다운로드 자료는 회수하지 못합니다. 기존 백업은 보존하며, 복원 시 삭제 계정을 다시 제거합니다.</li>
      </ul>
      <form onSubmit={submit}>
        <label htmlFor="withdraw-password">현재 비밀번호</label>
        <input id="withdraw-password" type="password" required maxLength={72} autoComplete="current-password" value={password}
          disabled={busy} onChange={event=>setPassword(event.target.value)} />
        <label className="consent-row"><input type="checkbox" required checked={acknowledged} disabled={busy}
          onChange={event=>setAcknowledged(event.target.checked)} />7일 유예와 기한 이후 최종 삭제 안내를 확인했고 탈퇴를 요청합니다.</label>
        {error&&<p className="error" role="alert">{error}</p>}
        <button type="submit" className="primary" disabled={busy||!acknowledged}>{busy?"처리 중…":"회원탈퇴 요청"}</button>
      </form>
      <Link href="/profile">내 프로필로 돌아가기</Link>
    </>}
  </section></main>;
}
