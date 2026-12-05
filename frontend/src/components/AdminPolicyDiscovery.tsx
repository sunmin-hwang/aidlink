"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { apiFetch } from "../lib/api";

type Run = { id: string; status: string; startedAt: string; nextAttemptAt: string; requestCount: number; limited: boolean; message: string | null };
type Candidate = { id: string; runId: string; url: string; discoveredFrom: string; anchorText: string; checkStatus: string; checkedAt: string;
  finalUrl: string | null; httpStatus: number | null; reason: string; title: string; excerpt: string; bodyHash: string;
  reviewStatus: string; reviewedBy: string | null; reviewEvidence: string | null };
type History = { runs: Run[]; candidates: Candidate[] };
type Event = { kind: string; url: string; status: string; http_status: number | null; reason: string; observed_at: string };
const labels: Record<string,string> = { CONTENT_MATCH:"본문 일치 후보", OTHER_PAGE:"본문 확인 필요", ERROR_PAGE:"오류 페이지", MAINTENANCE:"점검·이용 불가", CONNECTION_FAILED:"연결 실패", BLOCKED_URL:"차단 주소", RUNNING:"탐색 중", COMPLETED:"검수 대기", NO_MATCH:"일치 후보 없음", FAILED:"탐색 실패", PENDING:"검수 대기", APPROVED:"승인됨", REJECTED:"제외됨" };
const date = (value: string) => new Date(value).toLocaleString("ko-KR",{timeZone:"Asia/Seoul"});

export default function AdminPolicyDiscovery({ policyId, onBusy, onApproved }: { policyId: number; onBusy: (value: boolean) => void; onApproved: () => Promise<void> }) {
  const [data,setData]=useState<History|null>(null),[selected,setSelected]=useState<Candidate|null>(null);
  const [evidence,setEvidence]=useState(""),[confirmed,setConfirmed]=useState(false);
  const [busy,setBusy]=useState(false),[error,setError]=useState(""),[notice,setNotice]=useState("");
  const [events,setEvents]=useState<Event[]|null>(null);const pending=useRef(false);
  const path=`/api/v1/admin/policies/links/${policyId}/discovery`;
  const load=useCallback(async(signal?:AbortSignal)=>{
    const history=await apiFetch<History>(path,{signal,cache:"no-store"});
    if(!signal?.aborted)setData(history);return history;
  },[path]);
  useEffect(()=>{const controller=new AbortController();void load(controller.signal).catch(caught=>{if(!controller.signal.aborted)setError(message(caught));});return()=>controller.abort();},[load]);
  async function act(work:()=>Promise<void>){
    if(pending.current)return;pending.current=true;setBusy(true);onBusy(true);setError("");setNotice("");
    try{await work();await load();}catch(caught){setError(message(caught));}finally{pending.current=false;setBusy(false);onBusy(false);}
  }
  const latest=data?.runs[0];
  return <section className="source-discovery" aria-label="공식 원문 후보 탐색" aria-busy={busy}>
    <h4>공식 원문 후보 탐색</h4>
    <button type="button" disabled={busy||!data} onClick={()=>act(async()=>{
      const run=await apiFetch<Run>(path,{method:"POST"});setEvents(null);setSelected(null);setConfirmed(false);setEvidence("");setNotice(run.message??"탐색 결과를 확인해 주세요.");
    })}>공식 사이트에서 후보 찾기</button>
    {error&&<p className="error-banner" role="alert">{error}</p>}
    {notice&&<p role="status">{notice}</p>}
    {busy&&<p role="status">기관 사이트를 확인하고 있습니다…</p>}
    {latest&&<p>마지막 탐색: {labels[latest.status]??"확인 필요"} · {date(latest.startedAt)} · {latest.status==="FAILED"?"요청 수 확인 필요":`HTTP 요청 ${latest.requestCount}개`}{latest.limited?" · 탐색 한도 도달":""}<br/>다음 탐색: {date(latest.nextAttemptAt)}</p>}
    <p>수집된 신청 주소와 같은 기관의 검수 주소에서 후보를 찾습니다. 자동 결과는 게시되지 않으며, 출발 주소가 없거나 사이트에서 찾지 못한 원문은 직접 점검해야 합니다.</p>
    {data&&data.candidates.length===0&&<p>보관된 후보가 없습니다.</p>}
    <ul className="discovery-candidates">{data?.candidates.map(c=><li key={c.id}>
      <button type="button" disabled={busy} aria-pressed={selected?.id===c.id} onClick={()=>{setSelected(c);setEvidence("");setConfirmed(false);setError("");}}>
        {c.title||c.anchorText||"원문 후보"} · {labels[c.checkStatus]??"확인 필요"} · {labels[c.reviewStatus]??"확인 필요"}
      </button><span className="discovery-url">{c.url}</span>
    </li>)}</ul>
    {selected&&<div className="discovery-review">
      <h4>후보 검수</h4>
      <dl><dt>탐색 출발 주소</dt><dd>{selected.discoveredFrom}</dd><dt>발견한 링크</dt><dd>{selected.anchorText||"출발 주소 본문"}</dd>
        <dt>후보 주소</dt><dd>{selected.url}</dd><dt>최종 이동 주소</dt><dd>{selected.finalUrl||"확인 필요"}</dd>
        <dt>본문 점검</dt><dd>{labels[selected.checkStatus]??"확인 필요"} · HTTP {selected.httpStatus??"미확인"} · {date(selected.checkedAt)}</dd>
        <dt>판정 사유</dt><dd>{selected.reason}</dd><dt>보존 본문 발췌</dt><dd><details><summary>본문 발췌 보기</summary><p>{selected.excerpt||"읽을 수 있는 본문이 없습니다."}</p></details></dd></dl>
      {selected.checkStatus!=="BLOCKED_URL"&&<a href={selected.url} target="_blank" rel="noopener noreferrer">후보 본문 직접 열기 ↗</a>}
      <button type="button" disabled={busy||selected.reviewStatus!=="PENDING"} onClick={()=>act(async()=>{
        const result=await apiFetch<Candidate>(`${path}/candidates/${selected.id}/check`,{method:"POST"});setSelected(result);setConfirmed(false);setNotice("최근 점검 결과를 확인해 주세요. 반복 요청은 15분 동안 재사용합니다.");
      })}>이 후보 다시 점검</button>
      {selected.reviewStatus==="PENDING"?<>
        <label>후보 검수 근거<textarea rows={4} minLength={20} maxLength={4000} value={evidence} disabled={busy} onChange={e=>setEvidence(e.target.value)}/></label>
        <label className="source-link-confirm"><input type="checkbox" checked={confirmed} disabled={busy} onChange={e=>setConfirmed(e.target.checked)}/>제공기관·정책명·지원 대상·신청 절차를 직접 확인했습니다.</label>
        <button type="button" className="primary" disabled={busy||!confirmed||evidence.trim().length<20||selected.checkStatus!=="CONTENT_MATCH"} onClick={()=>act(async()=>{
          const result=await apiFetch<Candidate>(`${path}/candidates/${selected.id}/approve`,{method:"PUT",headers:{"Content-Type":"application/json"},body:JSON.stringify({evidence})});
          setSelected(result);setConfirmed(false);setNotice("검수한 원문을 게시했습니다.");await onApproved();
        })}>검수 근거로 후보 승인</button>
      </>:<p>{labels[selected.reviewStatus]} · {selected.reviewedBy}<br/>{selected.reviewEvidence}</p>}
    </div>}
    {data&&data.runs.length>0&&<details><summary>최근 탐색 이력</summary><p>최근 10회·후보 30개, 회차별 최근 요청·검수 100개까지 표시합니다.</p>
      <ul>{data.runs.map(run=><li key={run.id}>{date(run.startedAt)} · {labels[run.status]??"확인 필요"} · {run.status==="FAILED"?"요청 수 확인 필요":`${run.requestCount}개 요청`}
        <button type="button" disabled={busy} onClick={()=>act(async()=>{const result=await apiFetch<{events:Event[]}>(`${path}/${run.id}/events`);setEvents(result.events);})}>요청·검수 이력 보기</button></li>)}</ul>
      {events&&<ul>{events.map((event,i)=><li key={i}>{event.kind} · {event.status} · HTTP {event.http_status??"미확인"}<span className="discovery-url">{event.url}</span><p>{event.reason}</p></li>)}</ul>}
    </details>}
  </section>;
}
function message(caught:unknown){return caught instanceof Error?caught.message:"후보 요청을 처리하지 못했습니다.";}
