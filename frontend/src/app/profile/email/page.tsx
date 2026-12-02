"use client";

import { EmailChangeCard } from "../../../components/EmailChangeCard";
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
  const codeInput=useRef<HTMLInputElement>(null);
  const passwordInput=useRef<HTMLInputElement>(null);
  const verifiedBefore=useRef(false);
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
  useEffect(()=>{
    if(sentEmail) codeInput.current?.focus();
    else if(proof) newEmailInput.current?.focus();
    else if(verifiedBefore.current) passwordInput.current?.focus();
  },[proof,sentEmail]);

  async function perform(action:()=>Promise<void>) {
    if(busy) return;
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
      verifiedBefore.current=true;
      setProof(result.proof);setCode("");setSentEmail("");setExpiresAt("");setRemaining(0);
      setNotice("현재 비밀번호를 확인했습니다. 15분 안에 이메일 변경을 완료해 주세요.");
    });
  }
  async function sendCode() {
    // Discard the previous code even when delivery is uncertain.
    setCode("");setSentEmail("");setExpiresAt("");
    const result=await apiFetch<{expiresAt:string}>("/api/v1/me/email-change/request",{
      method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({proof,email}),
    });
    setSentEmail(email.trim().toLowerCase());setExpiresAt(result.expiresAt);setRemaining(60);
    setNotice("새 이메일로 인증번호를 보냈습니다.");
  }
  function request(event:React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if(coolingDown) return;
    void perform(sendCode);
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
  return <EmailChangeCard stage={done?4:!proof?1:sentEmail?3:2} currentEmail={currentEmail}
    password={password} email={email} code={code} sentEmail={sentEmail} expiresAt={expiresAt}
    busy={busy} remaining={remaining} error={error} notice={notice}
    headingRef={completed} passwordRef={passwordInput} emailRef={newEmailInput} codeRef={codeInput}
    onPassword={value=>{setPassword(value);setError("");}}
    onEmail={value=>{setEmail(value);setCode("");setSentEmail("");setExpiresAt("");setNotice("");setError("");}}
    onCode={value=>{setCode(value.replace(/[^0-9]/g,"").slice(0,6));setError("");}}
    onReauthenticate={reauthenticate} onRequest={request} onConfirm={confirm}
    onResend={()=>{if(!coolingDown) void perform(sendCode);}}
    onEditEmail={()=>{setCode("");setSentEmail("");setExpiresAt("");setNotice("");setError("");}}
    onRestart={()=>{setProof("");setCode("");setSentEmail("");setExpiresAt("");setNotice("");setError("");}}
    onReload={()=>window.location.reload()} />;
}
