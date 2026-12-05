"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import Link from "next/link";
import { briefingHref } from "../lib/briefing-display";
import { apiFetch } from "../lib/api";

type EmailStatus = { email: string; verified: boolean; available: boolean };
type Delivery = { id: string; briefingId: string; status: string; scheduledAt: string; sentAt: string | null; failureMessage: string | null };
const labels: Record<string, string> = { SCHEDULED: "예약됨", SENDING: "발송 중", SENT: "메일 서버 접수", FAILED: "발송 실패", UNKNOWN: "발송 결과 확인 필요", CANCELLED: "취소됨" };
const dateLabel = (value: string) => new Date(value).toLocaleString("ko-KR", { timeZone: "Asia/Seoul" });

export function BriefingEmailControls() {
  const [email, setEmail] = useState<EmailStatus | null>(null);
  const [deliveries, setDeliveries] = useState<Delivery[]>([]);
  const [token, setToken] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const pending = useRef(false);

  const load = useCallback(async (signal?: AbortSignal) => {
    const [status, history] = await Promise.all([
      apiFetch<EmailStatus>("/api/v1/me/briefing-email", { cache: "no-store", signal }),
      apiFetch<Delivery[]>("/api/v1/me/briefing-deliveries", { cache: "no-store", signal }),
    ]);
    if (!signal?.aborted) { setEmail(status); setDeliveries(history); }
  }, []);
  useEffect(() => {
    const controller = new AbortController();
    void load(controller.signal).catch(caught => { if (!controller.signal.aborted) setError(caught instanceof Error ? caught.message : "이메일 설정을 불러오지 못했습니다."); });
    return () => controller.abort();
  }, [load]);
  const waiting = deliveries.some(row => row.status === "SCHEDULED" || row.status === "SENDING");
  useEffect(() => {
    if (!waiting) return;
    const controller = new AbortController();
    const timer = setInterval(() => { void load(controller.signal).catch(() => {}); }, 10000);
    return () => { clearInterval(timer); controller.abort(); };
  }, [waiting, load]);

  async function action(work: () => Promise<void>) {
    if (pending.current) return;
    pending.current = true; setBusy(true); setError(null); setNotice(null);
    try { await work(); await load(); }
    catch (caught) { setError(caught instanceof Error ? caught.message : "이메일 요청을 처리하지 못했습니다."); }
    finally { pending.current = false; setBusy(false); }
  }
  return <section className="briefing-email" aria-label="브리핑 이메일 발송">
    <h2>이메일 · 발송 이력</h2>
    {error && <p className="error-banner" role="alert">{error}</p>}
    {notice && <p role="status">{notice}</p>}
    {email && <p>수신 주소: {email.email} · {email.verified ? "확인 완료" : "주소 확인 필요"}</p>}
    {email && !email.available && <p>이 계정은 이메일 발송을 이용할 수 없습니다.</p>}
    {email?.available && !email.verified && <div className="briefing-email-verification">
      <button type="button" disabled={busy} onClick={() => action(async () => {
        await apiFetch("/api/v1/me/briefing-email/verification", { method: "POST" });
        setNotice("확인 메일을 요청했습니다. 메일의 코드를 15분 안에 입력해 주세요.");
      })}>이메일 확인 코드 받기</button>
      <label>메일로 받은 확인 코드<input autoComplete="one-time-code" value={token} onChange={event => setToken(event.target.value.trim())} maxLength={48} /></label>
      <button type="button" disabled={busy || token.length !== 48} onClick={() => action(async () => {
        await apiFetch("/api/v1/me/briefing-email/confirmation", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ token }) });
        setToken(""); setNotice("수신 이메일을 확인했습니다.");
      })}>코드 확인</button>
    </div>}
    <h3>최근 발송 이력</h3>
    <button type="button" disabled={busy} onClick={() => action(async () => {})}>이력 새로고침</button>
    {deliveries.length === 0 && <p>발송 이력이 없습니다.</p>}
    <ul className="briefing-deliveries">{deliveries.map(row => <li key={row.id}>
      <strong>{labels[row.status] ?? "발송 상태 확인 필요"}</strong> · {dateLabel(row.scheduledAt)}
      {row.sentAt && <p>서버 접수: {dateLabel(row.sentAt)}</p>}
      {row.failureMessage && <p>{row.failureMessage}</p>}
      <p><Link href={briefingHref(row.briefingId)}>해당 보고서 열기</Link></p>
      {row.status === "SCHEDULED" && <button type="button" disabled={busy} onClick={() => action(async () => {
        await apiFetch(`/api/v1/me/briefing-deliveries/${row.id}`, { method: "DELETE" }); setNotice("예약을 취소했습니다.");
      })}>예약 취소</button>}
    </li>)}</ul>
    {deliveries.some(row => row.status === "SENT") && <p className="muted">메일 서버 접수 이후 실제 수신함 도착 여부는 확인되지 않았습니다.</p>}
    {deliveries.some(row => row.status === "UNKNOWN") && <p className="muted">결과가 확인되지 않은 메일은 자동 재발송하지 않습니다. 수신함을 먼저 확인해 주세요.</p>}
  </section>;
}
