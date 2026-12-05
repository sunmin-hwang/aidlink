"use client";

import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { apiFetch,ApiError } from "../../../lib/api";

export default function RecoverAccountPage() {
  const [email,setEmail]=useState("");
  const [password,setPassword]=useState("");
  const [proof,setProof]=useState("");
  const [deadline,setDeadline]=useState("");
  const [restore,setRestore]=useState(false);
  const [done,setDone]=useState(false);
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState("");
  const heading=useRef<HTMLHeadingElement>(null);
  useEffect(()=>{if(done) heading.current?.focus();},[done]);
  async function submit(event:React.FormEvent<HTMLFormElement>) {
    event.preventDefault();setBusy(true);setError("");
    try {
      if(!proof) {
        const result=await apiFetch<{proof:string;deletionDueAt:string}>("/api/v1/auth/recovery/authenticate",{
          method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({email,password}),
        });
        setProof(result.proof);setDeadline(result.deletionDueAt);setEmail("");
      } else {
        await apiFetch<void>("/api/v1/auth/recovery/restore",{
          method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({proof,restore}),
        });
        setProof("");setDeadline("");setRestore(false);setDone(true);
      }
    } catch(caught) {setError(caught instanceof ApiError?caught.message:"복구 요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.");}
    finally {setPassword("");setBusy(false);}
  }
  return <main className="auth-page"><div className="shell recovery-shell"><section className="auth-card" aria-labelledby="restore-title">
    <header className="auth-card-heading"><h1 className="account-outcome-title" id="restore-title" ref={heading} tabIndex={-1}>{done?"계정을 복구했어요":"탈퇴 취소 및 복구"}</h1>
      <p>{done?"기존 계정과 복구 대상 정보를 다시 이용할 수 있습니다. 직접 로그인해 주세요. 취소된 메일 예약은 자동으로 다시 보내지 않습니다.":"탈퇴 요청 후 7일 안에 본인 확인을 하고, 탈퇴 취소를 명시적으로 선택해야 복구됩니다."}</p></header>
    {done ? <div className="account-outcome-actions">
      <Link className="primary-link" href="/auth">로그인하러 가기</Link>
    </div> : <form onSubmit={submit}>
      {!proof?<>
        <label htmlFor="restore-email">가입 이메일</label><input id="restore-email" type="email" required maxLength={320} autoComplete="email" value={email} disabled={busy} onChange={event=>setEmail(event.target.value)} />
        <label htmlFor="restore-password">현재 비밀번호</label><input id="restore-password" type="password" required maxLength={72} autoComplete="current-password" value={password} disabled={busy} onChange={event=>setPassword(event.target.value)} />
        <Link href="/auth/forgot-password">비밀번호를 잊었나요?</Link>
      </>:<>
        <p role="status">복구 마감: {new Date(deadline).toLocaleString("ko-KR",{timeZone:"Asia/Seoul"})} (한국 시간)</p>
        <p>본인 확인은 5분 동안 유효하며 복구 마감 시각을 넘길 수 없습니다.</p>
        <label className="consent-row"><input type="checkbox" required checked={restore} disabled={busy} onChange={event=>setRestore(event.target.checked)} />탈퇴 요청을 취소하고 기존 계정을 복구하겠습니다.</label>
      </>}
      {error&&<p className="error" role="alert">{error}</p>}
      <button className="primary auth-submit" type="submit" disabled={busy||(!!proof&&!restore)}>{busy?"처리 중…":proof?"탈퇴 취소 및 복구":"본인 확인"}</button>
    </form>}
    {!done&&<div className="recovery-account-actions">
      <Link href="/auth">로그인으로 돌아가기</Link>
      {proof&&<button type="button" disabled={busy} onClick={()=>{setProof("");setDeadline("");setRestore(false);setError("");}}>본인 확인 다시 하기</button>}
    </div>}
  </section></div></main>;
}
