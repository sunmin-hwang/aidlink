"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { apiFetch } from "../lib/api";
import { briefingDateLabel } from "../lib/briefing-display";

type Settings = { configured: boolean; available: boolean; enabled: boolean; weekday: number; time: string; emailEnabled: boolean; nextRunAt: string | null; lastRun: null | { status?: string; message: string | null }; mode: "SUBSCRIPTION" | "TRIAL"; trialUsed: boolean };
type Email = { email: string; verified: boolean; available: boolean };
const days = ["월", "화", "수", "목", "금", "토", "일"];
const hours = Array.from({ length: 24 }, (_, hour) => String(hour).padStart(2, "0"));
export function BriefingScheduleControls({ onFailure }: { onFailure: (error: unknown) => void }) {
  const [settings, setSettings] = useState<Settings | null>(null);
  const [email, setEmail] = useState<Email | null>(null);
  const [weekday, setWeekday] = useState(4);
  const [time, setTime] = useState("09:00");
  const [emailEnabled, setEmailEnabled] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const dirty = useRef(false), pending = useRef(false), mounted = useRef(false), revision = useRef(0);
  const apply = useCallback((value: Settings, draft: boolean) => {
    setSettings(value);
    if (draft) { setWeekday(value.weekday); setTime(value.time.slice(0, 5)); setEmailEnabled(value.emailEnabled); dirty.current = false; }
  }, []);
  const load = useCallback(async (signal?: AbortSignal, reset = false) => {
    const version = revision.current;
    const [value, address] = await Promise.all([
      apiFetch<Settings>("/api/v1/me/briefing-schedule", { cache: "no-store", signal }),
      apiFetch<Email>("/api/v1/me/briefing-email", { cache: "no-store", signal }),
    ]);
    if (!signal?.aborted && mounted.current && !pending.current && version === revision.current) { apply(value, reset || !dirty.current); setEmail(address); setError(null); }
  }, [apply]);
  useEffect(() => {
    mounted.current = true;
    const controller = new AbortController();
    const refresh = () => { if (!pending.current) void load(controller.signal).catch(caught => {
      if (!controller.signal.aborted) { setError(caught instanceof Error ? caught.message : "일정을 불러오지 못했습니다."); onFailure(caught); }
    }); };
    refresh(); const timer = setInterval(refresh, 30000);
    return () => { mounted.current = false; controller.abort(); clearInterval(timer); };
  }, [load, onFailure]);
  async function save(enabled: boolean, useSaved = false) {
    if (pending.current || !settings) return;
    revision.current++; pending.current = true; setBusy(true); setError(null); setNotice(null);
    try {
      const value = await apiFetch<Settings>("/api/v1/me/briefing-schedule", { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ enabled, weekday: useSaved ? settings.weekday : weekday, time: useSaved ? settings.time : time, emailEnabled: useSaved ? settings.emailEnabled : emailEnabled }) });
      if (!mounted.current) return;
      apply(value, !useSaved || !dirty.current); setNotice(enabled ? (value.mode === "TRIAL" ? "체험 일정을 저장했습니다." : "주간 일정을 저장했습니다.") : "브리핑을 일시중지했습니다.");
    } catch (caught) { if (mounted.current) { setError(caught instanceof Error ? caught.message : "저장 상태를 확인해 주세요."); onFailure(caught); } }
    finally { pending.current = false; if (mounted.current) setBusy(false); }
  }
  const trial = settings?.mode === "TRIAL";
  const used = trial && settings.trialUsed;
  return <section className="briefing-schedule" aria-label="브리핑 일정">
    <div className="briefing-section-title"><h2>{trial ? "무료 1회 체험" : "받는 일정"}</h2><span className="briefing-status">{trial ? "1회" : "주 1회"}</span></div>
    {error && <div role="alert" className="error-banner"><p>{error}</p><button type="button" disabled={busy} onClick={() => { void load(undefined, true).catch(onFailure); }}>저장 상태 확인</button></div>}
    {notice && <p role="status" className="briefing-notice">{notice}</p>}
    {!settings && !error && <p role="status">일정을 불러오고 있습니다.</p>}
    {settings && used && <div className="briefing-trial-complete"><h3>체험을 완료했습니다.</h3><p>생성된 보고서와 PDF는 계속 열람할 수 있습니다.</p></div>}
    {settings && !used && <>
      {trial && <p className="briefing-trial-note">선택한 요일·시간에 한 번 제공됩니다. 체험 후 자동으로 종료됩니다.</p>}
      <form onSubmit={event => { event.preventDefault(); void save(true); }}>
        <fieldset disabled={busy || !settings.available}>
          <legend>요일 <span className="muted">하나 선택</span></legend>
          <div className="briefing-weekdays">{days.map((day, i) => <label key={day}><input type="radio" name="briefing-weekday" value={i + 1} checked={weekday === i + 1} onChange={() => { dirty.current = true; setWeekday(i + 1); }} /><span>{day}</span></label>)}</div>
          <div className="briefing-time"><span>시간 <span className="muted">한국시간</span></span><div className="briefing-time-fields">
            <select aria-label="브리핑 시" value={time.slice(0, 2)} onChange={event => { dirty.current = true; setTime(`${event.target.value}:${time.slice(3, 5)}`); }}>{hours.map(hour => <option key={hour} value={hour}>{hour}시</option>)}</select>
            <select aria-label="브리핑 분" value={time.slice(3, 5)} onChange={event => { dirty.current = true; setTime(`${time.slice(0, 2)}:${event.target.value}`); }}>{!["00", "30"].includes(time.slice(3, 5)) && <option value={time.slice(3, 5)} disabled>{time.slice(3, 5)}분 (기존)</option>}<option value="00">00분</option><option value="30">30분</option></select>
          </div></div>
          <label className="briefing-email-choice"><input type="checkbox" checked={emailEnabled} disabled={!emailEnabled && (!email?.verified || !email.available)} onChange={event => { dirty.current = true; setEmailEnabled(event.target.checked); }} /><span>이메일로도 받기<small>{trial ? "이번 브리핑 PDF 수신에 동의합니다." : "매주 생성된 브리핑 PDF 수신에 동의합니다."}</small></span></label>
          {emailEnabled && email && <p className="briefing-address">{email.email}</p>}
          {email && (!email.available || !email.verified) && <p className="muted">{!email.available ? "현재 이메일 발송을 이용할 수 없습니다." : "이메일을 확인한 뒤 수신을 설정할 수 있습니다."}</p>}
          <button type="submit" className="briefing-primary">{busy ? "저장 중…" : trial ? (settings.configured ? "체험 일정 저장" : "체험 예약") : settings.configured ? "일정 저장" : "주간 브리핑 시작"}</button>
        </fieldset>
      </form>
      <div className="briefing-next"><span>{settings.enabled ? "다음 브리핑" : settings.configured ? "일시중지 중" : "일정을 설정해 주세요"}</span>{settings.nextRunAt && <strong>{briefingDateLabel(settings.nextRunAt)}</strong>}</div>
      {!settings.available && <p role="status">현재 일정 설정을 이용할 수 없습니다.</p>}
      {settings.configured && <button type="button" className="briefing-pause" disabled={busy || (!settings.enabled && !settings.available)} onClick={() => void save(!settings.enabled, true)}>{settings.enabled ? "일시중지" : trial ? "다시 예약" : "다시 받기"}</button>}
      {settings.lastRun?.message && <p className="briefing-notice">{settings.lastRun.message}</p>}
    </>}
  </section>;
}
