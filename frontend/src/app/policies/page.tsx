import type { Metadata } from "next";
import Link from "next/link";
import { redirect } from "next/navigation";
import { serverApiBaseUrl } from "../../lib/api";
import {
  EMPLOYMENT_STATUS_OPTIONS,
  HOUSEHOLD_TYPE_OPTIONS,
  REGION_OPTIONS,
  regionLabel,
} from "../../lib/policy-display";
import type { PolicySearchPage, PolicySearchSort } from "../../lib/types";
import { paginationItems } from "../../lib/pagination";
import { PolicySummaryCard } from "../../components/PolicySummaryCard";
import { FeedbackState } from "../../components/FeedbackState";
import { POLICY_FILTER_NAMES as FILTER_NAMES, firstSearchValue as first, policiesHref } from "../../lib/policy-search-links";

export const dynamic = "force-dynamic";

export const metadata: Metadata = {
  title: "지원정책 검색 | AIDLINK",
  description: "정부·지자체·공공기관의 지원정책을 검색하고 공식 출처를 확인하세요.",
};

type SearchParams = Promise<Record<string, string | string[] | undefined>>;
type PolicyLoadResult = { result: PolicySearchPage | null; failed: boolean };

const SORT_OPTIONS: Array<{ value: PolicySearchSort; label: string }> = [
  { value: "relevance", label: "관련도순" },
  { value: "deadline", label: "마감 임박순" },
  { value: "recent", label: "최근 갱신순" },
  { value: "name", label: "정책명 가나다순" },
];

async function loadPolicies(params: Record<string, string | string[] | undefined>): Promise<PolicyLoadResult> {
  try {
    const query = new URLSearchParams();
    FILTER_NAMES.forEach((name) => {
      const value = first(params[name]);
      if (value) query.set(name, value);
    });
    query.set("page", String(parseRequestedPage(first(params.page)) - 1));
    query.set("size", "10");
    const response = await fetch(`${serverApiBaseUrl}/api/v1/policies/search?${query}`, { cache: "no-store", signal: AbortSignal.timeout(8000) });
    return response.ok
      ? { result: (await response.json()) as PolicySearchPage, failed: false }
      : { result: null, failed: true };
  } catch {
    return { result: null, failed: true };
  }
}

async function loadCategories(): Promise<string[] | null> {
  try {
    const response = await fetch(`${serverApiBaseUrl}/api/v1/policies/categories`, { cache: "no-store", signal: AbortSignal.timeout(8000) });
    if (!response.ok) return null;
    const categories: unknown = await response.json();
    return Array.isArray(categories) && categories.every(value => typeof value === "string" && value.trim())
      ? categories : null;
  } catch {
    return null;
  }
}

function parseRequestedPage(value: string): number {
  if (!/^\d+$/.test(value)) return 1;
  const parsed = Number.parseInt(value, 10);
  return Number.isSafeInteger(parsed) && parsed >= 1 ? parsed : 1;
}

function selectedSort(value: string): string {
  return SORT_OPTIONS.some((option) => option.value === value) ? value : "";
}

export default async function PoliciesPage({ searchParams }: { searchParams: SearchParams }) {
  const params = await searchParams;
  const requestedPage = parseRequestedPage(first(params.page));
  const [{ result, failed }, categories] = await Promise.all([loadPolicies(params), loadCategories()]);
  const normalizedPage = result && result.totalPages > 0 ? result.page + 1 : 1;
  if (!failed && result && first(params.page) && requestedPage !== normalizedPage) {
    redirect(policiesHref(params, normalizedPage));
  }
  const policies = result?.content ?? [];
  const category = first(params.category);
  const region = first(params.region);
  const advancedNames = ["provider", "age", "employment", "householdType"] as const;
  const advancedCount = advancedNames.filter(name => first(params[name])).length;
  const filterLabels: Record<string, string> = {
    q: `검색어: ${first(params.q)}`, category: `분야: ${category}`, region: `지역: ${regionLabel(region)}`,
    provider: `기관: ${first(params.provider)}`, age: `${first(params.age)}세`,
    employment: EMPLOYMENT_STATUS_OPTIONS.find(option => option.value === first(params.employment))?.label ?? "취업상태",
    householdType: HOUSEHOLD_TYPE_OPTIONS.find(option => option.value === first(params.householdType))?.label ?? "가구형태",
    openOnly: "현재 이용·신청 가능",
  };
  const activeFilters = FILTER_NAMES.filter(name => name !== "sort" && first(params[name]) && (name !== "openOnly" || first(params[name]) === "true"));

  return (
    <main className="page-shell shell policy-explorer">
      <header className="page-heading">
        <span className="eyebrow">01 — FIND</span>
        <h1>필요한 정책을<br />찾아보세요.</h1>
        <p>로그인 후 무료로 분야와 지역별 정책을 찾고, 지원 내용과 공식 신청 정보를 확인할 수 있습니다.</p>
      </header>

      <form className="search-panel policy-search-panel" action="/policies" key={policiesHref(params)}>
        <div className="policy-search-primary">
        <label className="policy-keyword">
          검색어
          <input name="q" defaultValue={first(params.q)} placeholder="정책명, 지원내용, 기관명" />
        </label>
        <label>
          분야
          <select name="category" defaultValue={category}>
            <option value="">전체 분야</option>
            {category && !categories?.includes(category) && <option value={category}>{category} (현재 선택)</option>}
            {categories?.map(value => <option value={value} key={value}>{value}</option>)}
          </select>
          {categories === null && <span role="status">분야 목록을 불러오지 못했습니다. 잠시 후 새로고침해 주세요.</span>}
        </label>
        <label>
          지역
          <select name="region" defaultValue={region}>
            <option value="">전체 지역</option>
            {REGION_OPTIONS.map((option) => <option value={option.value} key={option.value}>{option.label}</option>)}
          </select>
        </label>
        <label>
          정렬
          <select name="sort" defaultValue={selectedSort(first(params.sort))}>
            <option value="">기본 정렬</option>
            {SORT_OPTIONS.map((option) => <option value={option.value} key={option.value}>{option.label}</option>)}
          </select>
        </label>
        </div>
        <details className="policy-search-advanced" open={advancedCount > 0}>
          <summary>추가 조건 <span>{advancedCount ? `${advancedCount}개 적용 중` : "제공기관 · 나이 · 취업상태 · 가구형태"}</span></summary>
          <div className="policy-search-fields">
        <label>
          제공기관
          <input name="provider" defaultValue={first(params.provider)} placeholder="기관명" />
        </label>
        <label>
          현재 나이
          <input name="age" min="0" max="120" type="number" defaultValue={first(params.age)} placeholder="예: 29" />
        </label>
        <label>
          취업상태
          <select name="employment" defaultValue={first(params.employment)}>
            <option value="">전체 상태</option>
            {EMPLOYMENT_STATUS_OPTIONS.map((option) => <option value={option.value} key={option.value}>{option.label}</option>)}
          </select>
        </label>
        <label>
          가구형태
          <select name="householdType" defaultValue={first(params.householdType)}>
            <option value="">전체 형태</option>
            {HOUSEHOLD_TYPE_OPTIONS.map((option) => <option value={option.value} key={option.value}>{option.label}</option>)}
          </select>
        </label>
          </div>
        </details>
        <div className="policy-search-bottom">
          <div>
        <label className="checkbox-label"><input name="openOnly" type="checkbox" value="true" defaultChecked={first(params.openOnly) === "true"} />현재 이용·신청 가능한 정책만</label>
        <small className="availability-filter-note">별도 신청이 없거나 수집된 월별 일정에 해당하는 정책도 포함합니다. 정확한 사항은 공식 원문을 확인해 주세요.</small>
          </div>
          <div className="policy-search-actions"><Link className="secondary-link" href="/policies">초기화</Link><button className="primary compact" type="submit">정책 검색</button></div>
        </div>
      </form>

      {activeFilters.length > 0 && <nav className="active-policy-filters" aria-label="적용한 검색 조건">
        <span>적용한 조건</span>
        {activeFilters.map(name => <Link href={policiesHref(params, 1, [name])} key={name} aria-label={`${filterLabels[name]} 조건 해제`}>{filterLabels[name]} <span aria-hidden="true">×</span></Link>)}
        <Link className="clear-filters" href="/policies">전체 초기화</Link>
      </nav>}

      {!failed && result && <div className="list-heading">
          <strong>{result.totalElements.toLocaleString("ko-KR")}개 정책</strong>
          <span>{result.totalPages > 0 ? `${result.page + 1} / ${result.totalPages} 페이지` : "검색 결과 없음"}</span>
        </div>}

      {failed ? (
        <FeedbackState error title="정책을 불러오지 못했습니다." description="검색 조건은 유지되어 있습니다. 잠시 후 다시 시도해 주세요.">
          <a className="primary-link" href={policiesHref(params, requestedPage)}>다시 불러오기</a>
        </FeedbackState>
      ) : policies.length === 0 ? (
        <FeedbackState title="조건에 맞는 정책이 없습니다." description="검색어를 짧게 입력하거나 적용한 조건을 줄여보세요.">
          <Link className="primary-link" href="/policies">전체 정책 보기</Link>
        </FeedbackState>
      ) : (
        <div className="catalog-grid">
          {policies.map((policy) => <PolicySummaryCard policy={policy} key={policy.id} />)}
        </div>
      )}

      {!failed && result && result.totalPages > 1 && (
        <nav className="pagination" aria-label="정책 검색 결과 페이지">
          {result.first ? (
            <span className="pagination-direction disabled" aria-disabled="true">← 이전</span>
          ) : (
            <Link className="pagination-direction" href={policiesHref(params, result.page)}>← 이전</Link>
          )}
          <div className="pagination-pages">
            {paginationItems(result.page + 1, result.totalPages).map((item) => typeof item === "number" ? (
              item === result.page + 1 ? (
                <span className="pagination-page current" aria-current="page" key={item}>{item}</span>
              ) : (
                <Link
                  aria-label={`${item}페이지로 이동`}
                  className="pagination-page"
                  href={policiesHref(params, item)}
                  key={item}
                  prefetch={false}
                >{item}</Link>
              )
            ) : (
              <span className="pagination-ellipsis" aria-hidden="true" key={item}>…</span>
            ))}
          </div>
          {result.last ? (
            <span className="pagination-direction disabled" aria-disabled="true">다음 →</span>
          ) : (
            <Link className="pagination-direction" href={policiesHref(params, result.page + 2)}>다음 →</Link>
          )}
        </nav>
      )}
    </main>
  );
}

