"use client";

import Link from "next/link";
import { useCallback, useEffect, useRef, useState } from "react";
import { SimulationCard } from "../../components/SimulationCard";
import { FeedbackState } from "../../components/FeedbackState";
import { apiFetch, ApiError } from "../../lib/api";
import { paginationItems } from "../../lib/pagination";
import { HOUSEHOLD_TYPE_OPTIONS, HOUSING_TYPE_OPTIONS, REGION_OPTIONS, conditionValueLabel, simulationChangeLabel } from "../../lib/policy-display";
import { loadProfile, saveProfile } from "../../lib/profile-storage";
import { MAX_SIMULATION_COUNT, simulationChanges, simulationInputError, type SimulationDraft } from "../../lib/simulation-input";
import { initialSimulationFilters as initialFilters, readSimulationHistory, saveSimulationHistory, type SimulationFilters, type SimulationHistory } from "../../lib/simulation-history";
import type { SimulationChangeStatus, SimulationResult, SimulationSort, UserProfile } from "../../lib/types";

const changeStatuses: SimulationChangeStatus[] = ["NEWLY_ELIGIBLE", "LOST_ELIGIBILITY", "UNKNOWN_CHANGED", "UNCHANGED_ELIGIBLE", "UNCHANGED_NOT_ELIGIBLE"];
const sortOptions: Array<{ value: SimulationSort; label: string }> = [{ value: "importance", label: "변화 중요도순" }, { value: "name", label: "정책명 가나다순" }];
type SimulationError = { kind: "profile" | "comparison" | "session"; message: string };
const initialDraft: SimulationDraft = {
  event: "EMPLOYMENT", income: "2500000", weeklyHours: "40",
  region: "", housingType: "", householdType: "",
  maritalStatus: "", marriageHouseholdType: "", householdSize: "", childrenCount: "",
};
const comparedProfileFields = [
  { key: "employmentStatus", field: "EMPLOYMENT", label: "취업 상태" },
  { key: "personalMonthlyIncome", field: "PERSONAL_INCOME", label: "월 개인소득" },
  { key: "weeklyWorkHours", field: "WEEKLY_WORK_HOURS", label: "주당 근로시간" },
  { key: "regionCode", field: "REGION", label: "거주지역" },
  { key: "housingType", field: "HOUSING_TYPE", label: "주거 형태" },
  { key: "householdType", field: "HOUSEHOLD_TYPE", label: "가구 형태" },
  { key: "maritalStatus", field: "MARITAL_STATUS", label: "혼인 상태" },
  { key: "householdSize", field: "HOUSEHOLD_SIZE", label: "가구원 수" },
  { key: "childrenCount", field: "CHILDREN_COUNT", label: "자녀 수" },
] as const satisfies readonly { key: keyof UserProfile; field: string; label: string }[];

export default function SimulationPage() {
  const [profile, setProfile] = useState<UserProfile | null>(null);
  const [profileState, setProfileState] = useState<"loading" | "ready" | "missing">("loading");
  const [draft, setDraft] = useState<SimulationDraft>(initialDraft);
  const [filters, setFilters] = useState<SimulationFilters>(initialFilters);
  const [result, setResult] = useState<SimulationResult | null>(null);
  const [hasCompared, setHasCompared] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<SimulationError | null>(null);
  const [inputError, setInputError] = useState<string | null>(null);
  const requestSequence = useRef(0);
  const profileSequence = useRef(0);
  const pending = useRef(false);
  const lastAttempt = useRef({ page: 1, filters: initialFilters });
  const resultsHeading = useRef<HTMLHeadingElement>(null);
  const restoreAttempt = useRef<SimulationHistory | null>(null);

  const loadInputProfile = useCallback(async () => {
    const sequence = ++profileSequence.current;
    setProfileState("loading");
    setError(null);
    try {
      const serverProfile = await apiFetch<UserProfile>("/api/v1/me/profile");
      if (sequence !== profileSequence.current) return;
      const hasValues = Object.values(serverProfile).some(value => value !== null && value !== "");
      const resolved = hasValues ? serverProfile : loadProfile();
      if (hasValues) saveProfile(serverProfile);
      setProfile(resolved);
      setProfileState(resolved ? "ready" : "missing");
    } catch (caught) {
      if (sequence !== profileSequence.current) return;
      setProfile(null);
      setError(caught instanceof ApiError && caught.status === 401
        ? { kind: "session", message: "로그인 후 상황 변화를 비교할 수 있습니다." }
        : { kind: "profile", message: "잠시 후 다시 불러와 주세요." });
    }
  }, []);

  useEffect(() => {
    const saved = readSimulationHistory(window.history.state);
    if (saved) {
      setDraft(saved.draft);
      setFilters(saved.filters);
      if (saved.compared) restoreAttempt.current = saved;
    }
    void loadInputProfile();
    return () => { profileSequence.current++; requestSequence.current++; };
  }, [loadInputProfile]);

  function updateDraft<Key extends keyof SimulationDraft>(key: Key, value: SimulationDraft[Key]) {
    if (pending.current) return;
    const nextDraft = { ...draft, [key]: value };
    setDraft(nextDraft);
    saveSimulationHistory({ draft: nextDraft, filters: initialFilters, page: 1, compared: false }, window.history);
    setResult(null);
    setHasCompared(false);
    setError(null);
    setInputError(null);
    setFilters(initialFilters);
  }

  const simulate = useCallback(async (targetPage = 1, nextFilters = filters, focusResults = false) => {
    if (!profile || profileState !== "ready" || pending.current) return;
    const invalid = simulationInputError(draft);
    if (invalid) { setInputError(invalid); return; }
    pending.current = true;
    const sequence = ++requestSequence.current;
    lastAttempt.current = { page: targetPage, filters: { ...nextFilters } };
    setLoading(true);
    setError(null);
    setInputError(null);
    setHasCompared(true);
    const query = new URLSearchParams({ page: String(Math.max(targetPage - 1, 0)), size: "20", sort: nextFilters.sort });
    if (nextFilters.status) query.set("status", nextFilters.status);
    try {
      saveSimulationHistory({ draft, filters: nextFilters, page: targetPage, compared: true }, window.history);
      const simulation = await apiFetch<SimulationResult>(`/api/v1/simulations?${query}`, {
        method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ currentProfile: profile, changes: simulationChanges(draft) }),
      });
      if (sequence !== requestSequence.current) return;
      setResult(simulation);
      saveSimulationHistory({ draft, filters: nextFilters, page: simulation.page + 1, compared: true }, window.history);
      if (focusResults) resultsHeading.current?.focus();
    } catch (caught) {
      if (sequence !== requestSequence.current) return;
      setResult(null);
      setError(caught instanceof ApiError && caught.status === 401
        ? { kind: "session", message: "로그인 후 다시 비교해 주세요." }
        : { kind: "comparison", message: "같은 조건으로 다시 시도해 주세요." });
    } finally {
      pending.current = false;
      if (sequence === requestSequence.current) setLoading(false);
    }
  }, [draft, filters, profile, profileState]);

  useEffect(() => {
    if (profileState !== "ready" || !restoreAttempt.current) return;
    const target = restoreAttempt.current;
    restoreAttempt.current = null;
    void simulate(target.page, target.filters);
  }, [profileState, simulate]);

  function updateFilter<Key extends keyof SimulationFilters>(key: Key, value: SimulationFilters[Key]) {
    if (pending.current || error?.kind === "session") return;
    const nextFilters = { ...filters, [key]: value };
    setFilters(nextFilters);
    void simulate(1, nextFilters);
  }

  const blocked = profileState !== "ready" || !profile || loading || error?.kind === "session";
  const changes = profile && !simulationInputError(draft) ? simulationChanges(draft) : null;
  const changedFields = comparedProfileFields.filter(({ key }) => changes?.[key] != null && profile?.[key] !== changes[key]);

  return <main className="page-shell shell simulation-page">
    <header className="page-heading heading-with-action">
      <div><span className="eyebrow">04 — CHANGE</span><h1>상황이 바뀌면<br />지원도 달라질까요?</h1></div>
      <Link className="secondary-link" href="/profile">프로필 수정</Link>
    </header>
    {error?.kind === "profile" || error?.kind === "session" ? <FeedbackState error title={error.kind === "session" ? "다시 로그인해 주세요." : "프로필을 불러오지 못했습니다."} description={error.message}>
      {error.kind === "session" ? <Link className="primary-link" href="/auth?next=%2Fsimulation">로그인</Link> : <button className="primary compact" type="button" onClick={() => void loadInputProfile()}>프로필 다시 불러오기</button>}
    </FeedbackState> : profileState === "loading" ? <FeedbackState title="프로필을 불러오고 있습니다." description="" />
      : profileState === "missing" ? <FeedbackState title="먼저 프로필을 입력해 주세요." description="비교 기준이 될 현재 조건이 필요합니다."><Link className="primary-link" href="/profile">프로필 입력하기</Link></FeedbackState> : null}
    <div className="simulation-layout">
      <section className="simulation-control" aria-labelledby="simulation-input-heading">
        <h2 id="simulation-input-heading">어떤 변화가 생기나요?</h2>
        <form noValidate onSubmit={(event) => { event.preventDefault(); void simulate(1, filters, true); }}>
          <fieldset disabled={Boolean(blocked)}>
            <legend className="sr-only">변경 후 조건</legend>
            <label>상황 변화<select value={draft.event} onChange={(event) => updateDraft("event", event.target.value as SimulationDraft["event"])}>
              <option value="EMPLOYMENT">취업</option><option value="INCOME">소득 변화</option><option value="INDEPENDENCE">이사·주거 변화</option><option value="MARRIAGE">결혼</option><option value="CHILDBIRTH">출산·자녀 증가</option>
            </select></label>
            {(draft.event === "EMPLOYMENT" || draft.event === "INCOME") && <label>변경 후 월 개인소득 <span className="field-unit">원</span><input required min="0" step="1" inputMode="numeric" type="number" value={draft.income} aria-invalid={inputError ? true : undefined} aria-describedby={inputError ? "simulation-input-error" : undefined} onChange={(event) => updateDraft("income", event.target.value)} /></label>}
            {draft.event === "EMPLOYMENT" && <label>변경 후 주당 근로시간 <span className="field-unit">시간</span><input required min="0" max="168" step="1" inputMode="numeric" type="number" value={draft.weeklyHours} aria-invalid={inputError ? true : undefined} aria-describedby={inputError ? "simulation-input-error" : undefined} onChange={(event) => updateDraft("weeklyHours", event.target.value)} /></label>}
            {draft.event === "INDEPENDENCE" && <>
              <label>변경 후 거주지역<select value={draft.region} onChange={(event) => updateDraft("region", event.target.value as SimulationDraft["region"])}>
                <option value="">현재와 동일</option>
                {REGION_OPTIONS.map(option => <option value={option.value} key={option.value}>{option.label}</option>)}
              </select></label>
              <label>변경 후 주거 형태<select value={draft.housingType} onChange={(event) => updateDraft("housingType", event.target.value)}>
                <option value="">현재와 동일</option>
                {HOUSING_TYPE_OPTIONS.map(option => <option value={option.value} key={option.value}>{option.label}</option>)}
              </select></label>
              <label>변경 후 가구 형태<select value={draft.householdType} onChange={(event) => updateDraft("householdType", event.target.value)}>
                <option value="">현재와 동일</option>
                {HOUSEHOLD_TYPE_OPTIONS.map(option => <option value={option.value} key={option.value}>{option.value === "SINGLE" ? "1인 가구(독립)" : option.label}</option>)}
              </select></label>
            </>}
            {draft.event === "MARRIAGE" && <>
              <label>변경 후 혼인 상태<select value={draft.maritalStatus} onChange={(event) => updateDraft("maritalStatus", event.target.value as SimulationDraft["maritalStatus"])}>
                <option value="">현재와 동일</option>
                <option value="MARRIED">기혼</option>
              </select></label>
              <label>변경 후 가구 형태<select value={draft.marriageHouseholdType} onChange={(event) => updateDraft("marriageHouseholdType", event.target.value)}>
                <option value="">현재와 동일</option>
                {HOUSEHOLD_TYPE_OPTIONS.map(option => <option value={option.value} key={option.value}>{option.label}</option>)}
              </select></label>
              <label>변경 후 가구원 수 <span className="field-unit">명</span>
                <input type="number" inputMode="numeric" min="1" max={MAX_SIMULATION_COUNT} step="1" placeholder="현재와 동일" value={draft.householdSize}
                  aria-invalid={inputError ? true : undefined} aria-describedby={inputError ? "simulation-input-error" : undefined}
                  onChange={(event) => updateDraft("householdSize", event.target.value)} />
              </label>
            </>}
            {draft.event === "CHILDBIRTH" && <label>변경 후 자녀 수 <span className="field-unit">명</span>
              <input type="number" inputMode="numeric" min="0" max={MAX_SIMULATION_COUNT} step="1" placeholder="현재와 동일" value={draft.childrenCount}
                aria-invalid={inputError ? true : undefined} aria-describedby={inputError ? "simulation-input-error" : undefined}
                onChange={(event) => updateDraft("childrenCount", event.target.value)} />
            </label>}
          </fieldset>
          {changes && <section className="simulation-profile-changes" aria-labelledby="simulation-profile-changes-heading">
            <h3 id="simulation-profile-changes-heading">비교할 프로필 항목</h3>
            {changedFields.length ? <table>
              <thead><tr><td /><th scope="col">변경 전</th><th scope="col">변경 후</th></tr></thead>
              <tbody>{changedFields.map(({ key, field, label }) => <tr key={key}>
                <th scope="row">{label}</th>
                <td>{conditionValueLabel(field, profile?.[key])}</td>
                <td>{conditionValueLabel(field, changes[key])}</td>
              </tr>)}</tbody>
            </table> : <p>현재 프로필과 비교해 달라지는 입력값이 없습니다.</p>}
          </section>}
          {inputError && <p className="error" id="simulation-input-error" role="alert">{inputError}</p>}
          <button className="primary" disabled={Boolean(blocked)} type="submit">{loading ? "비교 중…" : hasCompared ? "다시 비교" : "변경 전후 비교"}</button>
        </form>
        <p className="simulation-save-note">저장된 프로필은 변경되지 않습니다.</p>
      </section>
      <section className="simulation-results" aria-label="상황 변화 비교 결과" aria-busy={loading}>
        <span className="sr-only" role="status">{loading ? "상황 변화 비교 중" : result ? `${result.totalElements}개 비교 결과` : ""}</span>
        {error?.kind === "comparison" && <FeedbackState error title="비교 결과를 불러오지 못했습니다." description={error.message}><button className="primary compact" type="button" disabled={loading} onClick={() => void simulate(lastAttempt.current.page, lastAttempt.current.filters, true)}>같은 조건으로 다시 비교</button></FeedbackState>}
        {loading && !result && <FeedbackState title="변경 전후 조건을 비교하고 있습니다." description="" />}
        {result && !error ? <>
          <div className="simulation-summary">{changeStatuses.map(status => <article className={status.toLowerCase()} key={status}><strong>{(result.summary[status] ?? 0).toLocaleString("ko-KR")}</strong><span>{simulationChangeLabel(status)}</span></article>)}</div>
          <section className="simulation-list-controls" aria-label="상황 변화 필터와 정렬">
            <label>변화 상태<select disabled={loading} value={filters.status} onChange={(event) => updateFilter("status", event.target.value as SimulationFilters["status"])}><option value="">전체 변화</option>{changeStatuses.map(status => <option value={status} key={status}>{simulationChangeLabel(status)}</option>)}</select></label>
            <label>정렬<select disabled={loading} value={filters.sort} onChange={(event) => updateFilter("sort", event.target.value as SimulationSort)}>{sortOptions.map(option => <option value={option.value} key={option.value}>{option.label}</option>)}</select></label>
          </section>
          <div className="list-heading"><h2 ref={resultsHeading} tabIndex={-1}>{result.totalElements.toLocaleString("ko-KR")}개 비교 결과</h2><span>{result.totalPages > 0 ? `${result.page + 1} / ${result.totalPages} 페이지` : ""}</span></div>
          <p className="simulation-uncertainty">추가 확인이 필요한 정책은 변화가 없다고 단정할 수 없습니다. 신청 전 공식 조건을 확인해 주세요.</p>
          {result.content.length > 0 ? <div className="change-list" data-pending={loading ? "" : undefined}>{result.content.map(policy => <SimulationCard policy={policy} key={policy.policyId} />)}</div>
            : <FeedbackState title="해당하는 비교 결과가 없습니다." description=""><button className="primary compact" type="button" disabled={loading} onClick={() => { setFilters(initialFilters); void simulate(1, initialFilters, true); }}>필터 초기화</button></FeedbackState>}
          {result.totalPages > 1 && <nav className="pagination" aria-label="상황 변화 결과 페이지">
            {result.first ? <span className="pagination-direction disabled" aria-disabled="true">← 이전</span> : <button className="pagination-direction" disabled={loading} type="button" onClick={() => simulate(result.page, filters, true)}>← 이전</button>}
            <div className="pagination-pages">{paginationItems(result.page + 1, result.totalPages).map(item => typeof item === "number" ? item === result.page + 1 ? <span className="pagination-page current" aria-current="page" key={item}>{item}</span> : <button aria-label={`${item}페이지로 이동`} className="pagination-page" disabled={loading} key={item} type="button" onClick={() => simulate(item, filters, true)}>{item}</button> : <span className="pagination-ellipsis" aria-hidden="true" key={item}>…</span>)}</div>
            {result.last ? <span className="pagination-direction disabled" aria-disabled="true">다음 →</span> : <button className="pagination-direction" disabled={loading} type="button" onClick={() => simulate(result.page + 2, filters, true)}>다음 →</button>}
          </nav>}
        </> : !loading && !error && <FeedbackState title="비교할 상황을 선택해 주세요." description="" />}
      </section>
    </div>
  </main>;
}
