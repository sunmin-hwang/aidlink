"use client";

import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { apiFetch, ApiError } from "../../../lib/api";

export default function ChangeEmailPage() {
  const [currentEmail,setCurrentEmail]=useState("");
  const [password,setPassword]=useState("");
  const [proof,setProof]=useState("");
  const [email,setEmail]=useState("");
  const [code,setCode]=useState("");
  const [sentEmail,setSentEmail]=useState("");
  const [expiresAt,setExpiresAt]=useState("");
  const [busy,setBusy]=useState(false);
  const [done,setDone]=useState(false);
  const [error,setError]=useState("");
  const [notice,setNotice]=useState("");
  const [remaining,setRemaining]=useState(0);
  const completed=useRef<HTMLHeadingElement>(null);
  const newEmailInput=useRef<HTMLInputElement>(null);
  const coolingDown=remaining>0;

  useEffect(()=>{
    apiFetch<{authenticated:boolean;email:string}>("/api/v1/auth/me").then(session=>{
      if(!session.authenticated) {window.location.replace("/auth?next=/profile/email");return;}
      setCurrentEmail(session.email);
    }).catch(()=>setError("계정 정보를 불러오지 못했습니다. 잠시 후 다시 시도해 주세요."));
  },[]);
  useEffect(()=>{
    if(!coolingDown) return;
    const timer=window.setInterval(()=>setRemaining(value=>Math.max(0,value-1)),1000);
    return ()=>window.clearInterval(timer);
  },[coolingDown]);
  useEffect(()=>{if(done) completed.current?.focus();},[done]);
  useEffect(()=>{if(proof) newEmailInput.current?.focus();},[proof]);

  async function perform(action:()=>Promise<void>) {
    setBusy(true);setError("");setNotice("");
    try {await action();}
    catch(caught) {setError(caught instanceof ApiError?caught.message:"요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.");}
    finally {setBusy(false);setPassword("");}
  }
  function reauthenticate(event:React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    void perform(async()=>{
      const result=await apiFetch<{proof:string;expiresAt:string}>("/api/v1/me/email-change/reauthenticate",{
        method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({password}),
      });
      setProof(result.proof);setCode("");setSentEmail("");setExpiresAt("");setRemaining(0);
      setNotice("현재 비밀번호를 확인했습니다. 15분 안에 이메일 변경을 완료해 주세요.");
    });
  }
  function request(event:React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    void perform(async()=>{
      // Discard the previous code even when delivery is uncertain.
      setCode("");setSentEmail("");setExpiresAt("");
      const result=await apiFetch<{expiresAt:string}>("/api/v1/me/email-change/request",{
        method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({proof,email}),
      });
      setSentEmail(email.trim().toLowerCase());setExpiresAt(result.expiresAt);setRemaining(60);
      setNotice("새 이메일로 인증번호를 보냈습니다. 메일의 숫자 6자리를 입력하고 변경을 확정해 주세요.");
    });
  }
  function confirm(event:React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    void perform(async()=>{
      await apiFetch<void>("/api/v1/me/email-change/confirm",{
        method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({proof,code}),
      });
      setProof("");setCode("");setEmail("");setCurrentEmail("");setSentEmail("");setExpiresAt("");setDone(true);
    });
  }
  return <main className="page-shell shell narrow-page">
    <section className="form-section email-change-panel" aria-labelledby="email-change-title">
      <header className="page-heading"><span className="eyebrow">ACCOUNT</span>
        <h1 id="email-change-title" ref={completed} tabIndex={-1}>{done?"이메일을 변경했어요":"로그인 이메일 변경"}</h1>
        <p>{done?"모든 기존 로그인 세션이 종료되었습니다. 새 이메일과 기존 비밀번호로 다시 로그인해 주세요. 이전 주소로 변경 알림을 보냅니다.":"현재 비밀번호를 확인한 뒤 새 이메일을 인증합니다. 인증을 완료하기 전에는 현재 주소를 유지합니다."}</p>
      </header>
      {done?<Link className="primary" href="/auth">로그인하러 가기</Link>:<>
        <p>현재 이메일: <strong>{currentEmail||"확인 중…"}</strong></p>
        {!proof?<form onSubmit={reauthenticate}>
          <label htmlFor="email-change-password">현재 비밀번호</label>
          <input id="email-change-password" type="password" required maxLength={72} autoComplete="current-password"
            disabled={busy||!currentEmail} value={password} onChange={event=>setPassword(event.target.value)} />
          <button type="submit" className="primary" disabled={busy||!currentEmail}>{busy?"확인 중…":"현재 비밀번호 확인"}</button>
        </form>:<>
          <p className="privacy-note">변경을 확정하면 모든 로그인 세션이 종료되고 이전 이메일로 예약된 미발송 브리핑은 취소됩니다.</p>
          <form onSubmit={request}>
            <label htmlFor="email-change-address">새 이메일</label>
            <input id="email-change-address" ref={newEmailInput} type="email" required maxLength={320} autoComplete="email" disabled={busy}
              value={email} onChange={event=>{setEmail(event.target.value);setCode("");setSentEmail("");setExpiresAt("");setNotice("");setError("");}} />
            <button type="submit" className="primary" disabled={busy||coolingDown}>{busy?"처리 중…":coolingDown?`재전송 ${remaining}초`:"새 이메일 인증 요청"}</button>
          </form>
          {sentEmail&&<form onSubmit={confirm}>
            <p>{sentEmail}로 보낸 인증번호를 입력해 주세요.</p>
            {expiresAt&&<p className="privacy-note">인증 만료: {new Date(expiresAt).toLocaleString("ko-KR",{timeZone:"Asia/Seoul"})} (한국 시간)</p>}
            <label htmlFor="email-change-code">새 이메일 인증번호</label>
            <input id="email-change-code" type="text" required inputMode="numeric" pattern="[0-9]{6}" maxLength={6} autoComplete="one-time-code"
              spellCheck={false} disabled={busy} value={code} onChange={event=>setCode(event.target.value.replace(/[^0-9]/g,"").slice(0,6))} />
            <button type="submit" className="primary" disabled={busy||code.length!==6}>{busy?"변경 중…":"이메일 변경 확정"}</button>
          </form>}
          <button className="secondary-link" type="button" disabled={busy} onClick={()=>{setProof("");setCode("");setSentEmail("");setExpiresAt("");setNotice("");setError("");}}>현재 비밀번호 다시 확인</button>
        </>}
        {notice&&<p role="status">{notice}</p>}
        {error&&<p className="error" role="alert">{error}</p>}
        <p><Link href="/profile">내 프로필로 돌아가기</Link></p>
      </>}
    </section>
  </main>;
}
