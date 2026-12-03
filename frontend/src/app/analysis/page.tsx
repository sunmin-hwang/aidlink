"use client";

import Link from "next/link";
import { useCallback, useEffect, useRef, useState } from "react";
import { AnalysisCard } from "../../components/AnalysisCard";
import { apiFetch, ApiError } from "../../lib/api";
import { paginationItems } from "../../lib/pagination";
import { eligibilityLabel, REGION_OPTIONS } from "../../lib/policy-display";
import { loadProfile, saveProfile } from "../../lib/profile-storage";
import { FeedbackState } from "../../components/FeedbackState";
import { analysisHref, readAnalysisLocation, initialAnalysisFilters as initialFilters, type AnalysisFilters, type AnalysisLocation } from "../../lib/analysis-links";
import type {
  EligibilityAnalysisPage,
  EligibilityAnalysisSort,
  EligibilityStatus,
  UserProfile,
} from "../../lib/types";

const statusOrder: EligibilityStatus[] = ["ELIGIBLE", "NEAR_MISS", "UNKNOWN", "NOT_ELIGIBLE"];

const sortOptions: Array<{ value: EligibilityAnalysisSort; label: string }> = [
  { value: "recommended", label: "추천순" },
  { value: "missing_count", label: "부족 조건 적은 순" },
  { value: "deadline", label: "마감 임박순" },
  { value: "name", label: "정책명 가나다순" },
];

type AnalysisError = { kind: "profile" | "analysis" | "session"; message: string };

export default function AnalysisPage() {
  const [profile, setProfile] = useState<UserProfile | null>(null);
  const [profileState, setProfileState] = useState<"loading" | "ready" | "missing">("loading");
  const [result, setResult] = useState<EligibilityAnalysisPage | null>(null);
  const [filters, setFilters] = useState<AnalysisFilters>(initialFilters);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<AnalysisError | null>(null);
  const [categories, setCategories] = useState<string[] | null>(null);
  const requestSequence = useRef(0);
  const profileSequence = useRef(0);
  const pending = useRef(false);
  const lastAttempt = useRef({ page: 1, filters: initialFilters });
  const resultsHeading = useRef<HTMLHeadingElement>(null);
  const restoreAttempt = useRef<AnalysisLocation | null>(null);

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
      setError(caught instanceof ApiError && caught.status === 401
        ? { kind: "session", message: "로그인 후 맞춤 분석을 이용할 수 있습니다." }
        : { kind: "profile", message: "프로필을 다시 불러와 주세요." });
    }
  }, []);

  useEffect(() => {
    restoreAttempt.current = readAnalysisLocation(window.location.search);
    if (restoreAttempt.current) setFilters(restoreAttempt.current.filters);
    void loadInputProfile();
    return () => { profileSequence.current++; requestSequence.current++; };
  }, [loadInputProfile]);

  const loadAnalysis = useCallback(async (targetPage: number, targetFilters: AnalysisFilters, focusResults = false) => {
    if (!profile || profileState !== "ready" || pending.current) return;
    pending.current = true;
    const sequence = ++requestSequence.current;
    lastAttempt.current = { page: targetPage, filters: { ...targetFilters } };
    setLoading(true);
    setError(null);
    const query = new URLSearchParams({
      page: String(targetPage - 1),
      size: "20",
      sort: targetFilters.sort,
    });
    if (targetFilters.status) query.set("status", targetFilters.status);
    if (targetFilters.category) query.set("category", targetFilters.category);
    if (targetFilters.region) query.set("region", targetFilters.region);

    try {
      window.history.replaceState(null, "", analysisHref(targetFilters, targetPage));
      const analysisPage = await apiFetch<EligibilityAnalysisPage>(
        `/api/v1/eligibility/analyze?${query}`,
        {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ profile }),
        },
      );
      if (sequence !== requestSequence.current) return;
      setResult(analysisPage);
      setCategories(analysisPage.categories);
      window.history.replaceState(null, "", analysisHref(targetFilters, analysisPage.page + 1));
      if (focusResults) resultsHeading.current?.focus();
    } catch (caught) {
      if (sequence !== requestSequence.current) return;
      setResult(null);
      setError(caught instanceof ApiError && caught.status === 401
        ? { kind: "session", message: "로그인 후 맞춤 분석을 이용할 수 있습니다." }
        : { kind: "analysis", message: "잠시 후 같은 조건으로 다시 시도해 주세요." });
    } finally {
      pending.current = false;
      if (sequence === requestSequence.current) setLoading(false);
    }
  }, [profile, profileState]);

  useEffect(() => {
    if (profileState !== "ready" || !restoreAttempt.current) return;
    const target = restoreAttempt.current;
    restoreAttempt.current = null;
    void loadAnalysis(target.page, target.filters);
  }, [profileState, loadAnalysis]);

  function updateFilter<Key extends keyof AnalysisFilters>(
    key: Key,
    value: AnalysisFilters[Key],
  ) {
    if (pending.current) return;
    const nextFilters = { ...filters, [key]: value };
    setFilters(nextFilters);
    if (categories !== null) void loadAnalysis(1, nextFilters);
  }

  const recoveryTarget = restoreAttempt.current ?? (categories !== null ? lastAttempt.current : null);
  const loginHref = `/auth?next=${encodeURIComponent(recoveryTarget ? analysisHref(recoveryTarget.filters, recoveryTarget.page) : "/analysis")}`;

  return (
    <main className="page-shell shell analysis-page">
      <header className="page-heading heading-with-action">
        <div><span className="eyebrow">03 — MATCH</span><h1>내 조건과 맞는<br />정책을 확인하세요.</h1></div>
        <div className="analysis-heading-actions">
          <Link className="secondary-link" href="/profile">프로필 수정</Link>
          <button className="primary" type="button" disabled={!profile || profileState !== "ready" || loading || error?.kind === "session"} onClick={() => loadAnalysis(1, filters)}>{loading ? "분석 중…" : categories !== null ? "다시 분석" : "현재 조건 분석"}</button>
        </div>
      </header>

      {error && <FeedbackState error title={error.kind === "session" ? "다시 로그인해 주세요." : error.kind === "profile" ? "프로필을 불러오지 못했습니다." : "분석 결과를 불러오지 못했습니다."} description={error.message}>
        {error.kind === "session" ? <Link className="primary-link" href={loginHref}>로그인</Link> : <button className="primary compact" type="button" disabled={loading} onClick={() => error.kind === "profile" ? void loadInputProfile() : void loadAnalysis(lastAttempt.current.page, lastAttempt.current.filters)}>다시 불러오기</button>}
      </FeedbackState>}
      {!error && profileState === "loading" && <FeedbackState title="프로필을 불러오고 있습니다." description="잠시만 기다려 주세요." />}
      {!error && profileState === "missing" && <FeedbackState title="먼저 프로필을 입력해 주세요." description="모르는 항목은 비워두어도 됩니다.">
        <Link className="primary-link" href="/profile">프로필 입력하기</Link>
      </FeedbackState>}
      {result && !error && (
          <div className="summary-grid analysis-summary">
            {statusOrder.map((status) => <article className={`summary ${status.toLowerCase()}`} key={status}><strong>{(result.summary[status] ?? 0).toLocaleString("ko-KR")}</strong><span>{eligibilityLabel(status)}</span></article>)}
          </div>
      )}

      {categories !== null && (
          <section className="analysis-controls" aria-label="맞춤 분석 필터와 정렬">
            <label>
              판정 상태
              <select disabled={loading || error?.kind === "session"} value={filters.status} onChange={(event) => updateFilter("status", event.target.value as AnalysisFilters["status"])}>
                <option value="">전체 상태</option>
                {statusOrder.map((status) => <option value={status} key={status}>{eligibilityLabel(status)}</option>)}
              </select>
            </label>
            <label>
              분야
              <select disabled={loading || error?.kind === "session"} value={filters.category} onChange={(event) => updateFilter("category", event.target.value)}>
                <option value="">전체 분야</option>
                {filters.category && !categories.includes(filters.category) && <option value={filters.category}>{filters.category}</option>}
                {categories.map((category) => <option value={category} key={category}>{category}</option>)}
              </select>
            </label>
            <label>
              지역
              <select disabled={loading || error?.kind === "session"} value={filters.region} onChange={(event) => updateFilter("region", event.target.value)}>
                <option value="">전체 지역</option>
                {REGION_OPTIONS.map((option) => <option value={option.value} key={option.value}>{option.label}</option>)}
              </select>
            </label>
            <label>
              정렬
              <select disabled={loading || error?.kind === "session"} value={filters.sort} onChange={(event) => updateFilter("sort", event.target.value as EligibilityAnalysisSort)}>
                {sortOptions.map((option) => <option value={option.value} key={option.value}>{option.label}</option>)}
              </select>
            </label>
          </section>
      )}

      {loading && !result && !error && <FeedbackState title="정책 조건을 비교하고 있습니다." description="잠시만 기다려 주세요." />}
      {result && !error && <>
          <div className="list-heading" aria-live="polite">
            <h2 ref={resultsHeading} tabIndex={-1}>{result.totalElements.toLocaleString("ko-KR")}개 분석 결과</h2>
            <span>{result.totalPages > 0 ? `${result.page + 1} / ${result.totalPages} 페이지` : "검색 결과 없음"}</span>
          </div>

          {result.content.length > 0 ? (
            <div className="policy-list analysis-list" aria-busy={loading} data-pending={loading ? "" : undefined}>
              {result.content.map((analysis) => <AnalysisCard analysis={analysis} open={analysis.eligibilityStatus === "NEAR_MISS"} key={analysis.policyId} />)}
            </div>
          ) : (
            <FeedbackState title="조건에 맞는 분석 결과가 없습니다." description="판정 상태나 분야, 지역 필터를 바꿔보세요.">
              <button className="primary compact" type="button" disabled={loading} onClick={() => { setFilters(initialFilters); void loadAnalysis(1, initialFilters); }}>필터 초기화</button>
            </FeedbackState>
          )}

          {result.totalPages > 1 && (
            <nav className="pagination" aria-label="맞춤 분석 결과 페이지">
              {result.first ? (
                <span className="pagination-direction disabled" aria-disabled="true">← 이전</span>
              ) : (
                <button className="pagination-direction" disabled={loading} type="button" onClick={() => loadAnalysis(result.page, filters, true)}>← 이전</button>
              )}
              <div className="pagination-pages">
                {paginationItems(result.page + 1, result.totalPages).map((item) => typeof item === "number" ? (
                  item === result.page + 1 ? (
                    <span className="pagination-page current" aria-current="page" key={item}>{item}</span>
                  ) : (
                    <button aria-label={`${item}페이지로 이동`} className="pagination-page" disabled={loading} key={item} type="button" onClick={() => loadAnalysis(item, filters, true)}>{item}</button>
                  )
                ) : (
                  <span className="pagination-ellipsis" aria-hidden="true" key={item}>…</span>
                ))}
              </div>
              {result.last ? (
                <span className="pagination-direction disabled" aria-disabled="true">다음 →</span>
              ) : (
                <button className="pagination-direction" disabled={loading} type="button" onClick={() => loadAnalysis(result.page + 2, filters, true)}>다음 →</button>
              )}
            </nav>
          )}
        </>}
      {!result && !loading && !error && profileState === "ready" && <FeedbackState title="아직 분석 결과가 없습니다." description="" />}
    </main>
  );
}
