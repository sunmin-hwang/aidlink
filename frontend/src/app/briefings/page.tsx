"use client";

import Link from "next/link";
import { useCallback, useEffect, useRef, useState } from "react";
import { apiFetch, ApiError, clientApiBaseUrl, parseApiResponse } from "../../lib/api";
import { BriefingEmailControls } from "../../components/BriefingEmailControls";
import { BriefingScheduleControls } from "../../components/BriefingScheduleControls";
import { BriefingPolicyCard } from "../../components/BriefingPolicyCard";
import { briefingDateLabel, briefingFailureGuidance, briefingHref, readBriefingId, type BriefingReport, type BriefingSummary } from "../../lib/briefing-display";
import "./briefings.css";

export default function BriefingsPage() {
  const [access, setAccess] = useState<boolean | null>(null);
  const [subscribed, setSubscribed] = useState(true);
  const [trialUsed, setTrialUsed] = useState(false);
  const [history, setHistory] = useState<BriefingSummary[]>([]);
  const [report, setReport] = useState<BriefingReport | null>(null);
  const [busy, setBusy] = useState(false);
  const [downloading, setDownloading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [loginReturn, setLoginReturn] = useState<string | null>(null);
  const blocked = useRef(false);
  const [reportError, setReportError] = useState<string | null>(null);
  const [pdfError, setPdfError] = useState<string | null>(null);
  const [attempt, setAttempt] = useState(0);
  const sequence = useRef(0), selection = useRef<string | null>(null), pdfPending = useRef(false), mounted = useRef(false);
  const protectedFailure = useCallback((caught: unknown) => {
    if (!(caught instanceof ApiError) || (caught.status !== 401 && caught.status !== 403)) return false;

    blocked.current = true;
    sequence.current++;
    selection.current = null;
    setReport(null);
    setHistory([]);
    setBusy(false);
    setAccess(false);
    setError(null);
    setLoginReturn(caught.status === 401 ? briefingHref(readBriefingId(window.location.search)) : null);
    return true;
  }, []);
  const openReport = useCallback(async (id: string) => {
    const requestId = ++sequence.current; selection.current = id;
    setBusy(true); setReportError(null); setPdfError(null); setReport(null);
    try {
      const result = await apiFetch<BriefingReport>(`/api/v1/me/briefings/${id}`, { cache: "no-store" });
      if (mounted.current && requestId === sequence.current) setReport(result);
    } catch (caught) { if (mounted.current && requestId === sequence.current) {
      if (!protectedFailure(caught)) {
        setReportError(caught instanceof ApiError && caught.status === 404 ? "이 브리핑을 찾을 수 없습니다." : "브리핑을 불러오지 못했습니다.");
      }
    } } finally { if (mounted.current && requestId === sequence.current) setBusy(false); }
  }, [protectedFailure]);
  useEffect(() => {
    mounted.current = true; let loading = false, allowed = false;
    const controller = new AbortController();
    async function load(initial: boolean) {
      if (loading || blocked.current) return;
      loading = true;
      try {
        const [result, rows] = await Promise.all([
          apiFetch<{ enabled: boolean; subscribed: boolean; trialUsed: boolean }>("/api/v1/me/briefing-access", { cache: "no-store", signal: controller.signal }),
          apiFetch<BriefingSummary[]>("/api/v1/me/briefings", { cache: "no-store", signal: controller.signal }),
        ]);
        if (controller.signal.aborted || blocked.current) return;
        setAccess(result.enabled); setSubscribed(result.subscribed); setTrialUsed(result.trialUsed); setError(null);
        allowed = result.enabled; if (!allowed) return;
        if (controller.signal.aborted) return;
        setHistory(rows); setError(null);
        const id = initial ? readBriefingId(window.location.search) ?? rows[0]?.id : !selection.current ? rows[0]?.id : null;
        if (id) { window.history.replaceState(null, "", briefingHref(id)); void openReport(id); }
      } catch (caught) {
        if (!controller.signal.aborted && !blocked.current && !protectedFailure(caught)) {
          setError(caught instanceof Error ? caught.message : "목록을 불러오지 못했습니다.");
        }
      }
      finally { loading = false; }
    }
    const pop = () => { if (blocked.current) return; const id = readBriefingId(window.location.search); if (id) void openReport(id); else { sequence.current++; selection.current = null; setReport(null); setBusy(false); setReportError(null); } };
    void load(true);
    const timer = setInterval(() => { if (allowed && !controller.signal.aborted) void load(false); }, 30000);
    window.addEventListener("popstate", pop);
    return () => { mounted.current = false; controller.abort(); sequence.current++; clearInterval(timer); window.removeEventListener("popstate", pop); };
  }, [attempt, openReport, protectedFailure]);
  function selectReport(id: string) {
    if (!id || !readBriefingId(`?report=${id}`)) return;
    window.history.pushState(null, "", briefingHref(id)); void openReport(id);
  }
  async function downloadPdf() {
    if (!report || report.status !== "COMPLETED" || pdfPending.current) return;
    const id = report.id; pdfPending.current = true; setDownloading(true); setPdfError(null);
    try {
      const response = await fetch(`${clientApiBaseUrl}/api/v1/me/briefings/${id}/pdf`, { credentials: "include", cache: "no-store" });
      if (!response.ok) await parseApiResponse(response);
      const blob = await response.blob();
      if (!mounted.current || selection.current !== id) return;
      const url = URL.createObjectURL(blob), anchor = document.createElement("a");
      anchor.href = url; anchor.download = report.pdfFilename ?? `aidlink-briefing-${id}.pdf`; anchor.click(); setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (caught) {
      if (mounted.current && !protectedFailure(caught)) setPdfError("PDF를 받지 못했습니다. 다시 시도해 주세요.");
    }
    finally { pdfPending.current = false; if (mounted.current) setDownloading(false); }
  }
  return <main className="page-shell shell briefings-page">
    <header className="page-heading"><h1>정책 브리핑</h1>{access === true && <Link href="/profile">프로필 확인·수정 →</Link>}</header>
    {error && <div className="error-banner" role="alert"><p>{error}</p>{access !== false && <button type="button" onClick={() => setAttempt(value => value + 1)}>다시 불러오기</button>}</div>}
    {access === null && !error && <p role="status">브리핑을 불러오고 있습니다.</p>}
    {access === false && <section className="empty-state">
      <h2>{loginReturn ? "로그인이 만료되었습니다." : "브리핑을 이용할 수 없습니다."}</h2>
      <div className="briefing-links">
        {loginReturn && <Link className="primary-link" href={{ pathname: "/auth", query: { next: loginReturn } }}>다시 로그인</Link>}
        <Link href="/policies">무료 정책 검색</Link>
      </div>
    </section>}
    {access === true && <>
      <div className="weekly-briefing-layout">
        <aside className="weekly-briefing-sidebar"><BriefingScheduleControls onFailure={protectedFailure} />
          <section className="weekly-history" aria-label="최근 브리핑"><h2>지난 브리핑</h2>
            {history.length === 0 ? <p className="muted">아직 도착한 브리핑이 없습니다.</p> : <>
              <label className="briefing-mobile-history">보고서 선택<select value={report?.id ?? ""} onChange={event => selectReport(event.target.value)}><option value="" disabled>브리핑 선택</option>{history.map(row => <option key={row.id} value={row.id}>{briefingDateLabel(row.createdAt)}{row.status === "FAILED" ? " · 생성 실패" : ""}</option>)}</select></label>
              <ul className="briefing-desktop-history">{history.map(row => <li key={row.id}><button type="button" aria-pressed={report?.id === row.id} onClick={() => selectReport(row.id)}>{briefingDateLabel(row.createdAt)}<span>{row.status === "FAILED" ? "생성 실패" : "보고서 보기 →"}</span></button></li>)}</ul>
            </>}
          </section>
        </aside>
        <section className="weekly-briefing-report" aria-label="브리핑 결과" aria-busy={busy}>
          {busy && <p role="status">브리핑을 불러오고 있습니다.</p>}
          {reportError && <div className="error-banner" role="alert"><p>{reportError}</p><button type="button" onClick={() => { if (selection.current) void openReport(selection.current); }}>다시 불러오기</button></div>}
          {report?.status === "FAILED" && <div className="empty-state"><h2>이번 브리핑을 만들지 못했습니다.</h2><p>{briefingFailureGuidance(subscribed, trialUsed)}</p></div>}
          {report?.content && <>
            <header className="briefing-report-heading"><span className="eyebrow">WEEKLY REPORT</span><div><h2>{report.content.evaluationDate}<br />맞춤 정책 모아보기</h2><button type="button" disabled={downloading} onClick={downloadPdf}>{downloading ? "PDF 준비 중…" : "PDF 다운로드 ↓"}</button></div><p>정책 {report.content.items.length}건 · {briefingDateLabel(report.createdAt)} 기준</p></header>
            {pdfError && <div role="alert" className="error-banner">{pdfError} <button type="button" disabled={downloading} onClick={downloadPdf}>PDF 다시 받기</button></div>}
            <p className="briefing-guidance">추천은 최종 자격을 보장하지 않습니다. 신청 조건과 일정은 공식 안내를 확인해 주세요.</p>
            {report.content.candidateLimitReached && <p className="briefing-notice">일부 정책을 검토한 결과입니다. 정책 검색에서 더 확인할 수 있습니다.</p>}
            {report.content.items.length === 0 && <div className="empty-state"><h3>이번에 담을 정책이 없습니다.</h3><Link href="/policies">정책 검색하기 →</Link></div>}
            {report.content.items.map((item, index) => <BriefingPolicyCard key={item.policyId} item={item} index={index} />)}
          </>}
          {!report && !busy && !reportError && <div className="empty-state"><span className="eyebrow">WEEKLY BRIEFING</span><h2>한 주의 정책을 한눈에</h2><p>{subscribed ? "설정한 요일과 시간에 브리핑이 도착합니다." : "무료로 한 번, 내 조건에 맞춘 브리핑을 받아보세요."}</p></div>}
        </section>
      </div>
      <details className="briefing-email-details"><summary>이메일 확인 · 발송 이력</summary><BriefingEmailControls /></details>
    </>}
  </main>;
}
