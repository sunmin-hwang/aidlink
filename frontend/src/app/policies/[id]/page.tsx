import type { Metadata } from "next";
import Link from "next/link";
import { cache } from "react";
import { notFound } from "next/navigation";
import { serverApiBaseUrl } from "../../../lib/api";
import {
  applicationMethodDescription,
  officialUpdateDate,
  regionLabel,
  splitPolicyText,
  summarizePolicyText,
} from "../../../lib/policy-display";
import type { RuleNode } from "../../../lib/types";
import { BookmarkButton } from "../../../components/BookmarkButton";
import { ApplicationPeriodDisplay } from "../../../components/ApplicationPeriodDisplay";
import { policyLinks } from "../../../lib/policy-links";
import { fetchPolicy } from "../../../lib/load-policy";
import { firstSearchValue, policySearchReturnHref, type PolicySearchParams } from "../../../lib/policy-search-links";

export const dynamic = "force-dynamic";

type Params = Promise<{ id: string }>;

const loadPolicy = cache((id: string) => fetchPolicy(id, serverApiBaseUrl));

export async function generateMetadata({ params }: { params: Params }): Promise<Metadata> {
  const policy = await loadPolicy((await params).id).catch(() => undefined);
  if (policy === undefined) return { title: "정책 정보를 불러오지 못했습니다 | AIDLINK" };
  return policy
    ? { title: `${policy.name} | AIDLINK`, description: policy.description }
    : { title: "정책을 찾을 수 없습니다 | AIDLINK" };
}

function RuleTree({ node }: { node: RuleNode }) {
  if (node.children) {
    const type = node.type === "OR" ? "아래 조건 중 하나" : "아래 조건 모두";
    return (
      <div className="rule-group" role="group" aria-label={type}>
        <strong aria-hidden="true">{type}</strong>
        <div className="rule-children">
          {node.children.map((child, index) => <RuleTree node={child} key={index} />)}
        </div>
      </div>
    );
  }
  return (
    <div className="rule-leaf">
      <p>{node.description || "공식 안내에서 세부 조건을 확인해 주세요."}</p>
    </div>
  );
}

function PolicyItemList({ items }: { items: string[] }) {
  return (
    <ul className="policy-content-list">
      {items.map((item, index) => <li key={`${item}-${index}`}>{item}</li>)}
    </ul>
  );
}

function PolicyFullText({ value, items = splitPolicyText(value) }: { value: string; items?: string[] }) {
  if (items.length <= 1) {
    return <p className="policy-section-copy policy-full-copy">{items[0] ?? value}</p>;
  }

  return <PolicyItemList items={items} />;
}

function ReadablePolicyText({ value }: { value: string }) {
  const items = splitPolicyText(value);

  if (items.length <= 1 && value.length <= 140) {
    return <p className="policy-section-copy">{items[0] ?? "안내 정보가 없습니다."}</p>;
  }

  return (
    <div className="policy-content-block">
      <p className="policy-section-copy policy-summary-copy">{summarizePolicyText(value, 110)}</p>
      <details className="policy-more">
        <summary><span>전체 내용 보기</span><b aria-hidden="true">＋</b></summary>
        <PolicyFullText value={value} items={items} />
      </details>
    </div>
  );
}

function ApplicationDetailValue({ value, label }: { value: string; label: string }) {
  if (value.length <= 110) return <dd>{value}</dd>;

  return (
    <dd>
      <details className="application-more">
        <summary aria-label={`${label} 전체 내용`}>
          <span>{summarizePolicyText(value, 78)}</span>
          <b aria-hidden="true">
            <span className="expand-label">전체 보기</span>
            <span className="collapse-label">접기</span>
          </b>
        </summary>
        <div className="policy-content-block application-full-content">
          <PolicyFullText value={value} />
        </div>
      </details>
    </dd>
  );
}

export default async function PolicyDetailPage({ params, searchParams }: {
  params: Params; searchParams: Promise<PolicySearchParams>;
}) {
  const [{ id }, query] = await Promise.all([params, searchParams]);
  const policy = await loadPolicy(id);
  if (!policy) notFound();
  const links = policyLinks(policy.applicationUrl, policy.sourceUrl);
  const searchHref = policySearchReturnHref(firstSearchValue(query.from));

  return (
    <main className="page-shell shell policy-detail-page">
      <Link className="back-link" href={searchHref}>← {searchHref === "/policies" ? "정책 목록" : "검색 결과"}</Link>
      <article className="policy-hero">
        <div className="policy-detail-topline">
          <div className="catalog-meta"><span>{policy.category}</span><span>{regionLabel(policy.regionCode)}</span></div>
          <BookmarkButton policyId={policy.id} />
        </div>
        <h1>{policy.name}</h1>
        <p>{policy.description}</p>
      </article>

      <section aria-label="정책 핵심 요약" className="policy-overview-grid">
        <article>
          <span className="overview-label">지원 대상</span>
          <strong>{summarizePolicyText(policy.targetDescription, 48) || "제공기관 확인"}</strong>
        </article>
        <article>
          <span className="overview-label">지원 혜택</span>
          <strong>{summarizePolicyText(policy.supportContent, 48) || "제공기관 확인"}</strong>
        </article>
        <article>
          <span className="overview-label">신청 기간</span>
          <ApplicationPeriodDisplay policy={policy} />
        </article>
      </section>

      <nav className="policy-section-nav" aria-label="정책 상세 항목">
        <a href="#policy-benefit">지원 내용</a>
        <a href="#policy-eligibility">지원 대상</a>
        <a href="#policy-application">신청 안내</a>
        <a href="#policy-comparison">비교 항목</a>
      </nav>

      <div className="detail-layout">
        <section className="detail-card">
          <section className="policy-info-section">
            <div className="policy-section-heading">
              <span aria-hidden="true">01</span>
              <h2 id="policy-benefit" tabIndex={-1}>어떤 지원을 받나요?</h2>
            </div>
            <ReadablePolicyText value={policy.supportContent} />
          </section>

          <section className="policy-info-section">
            <div className="policy-section-heading">
              <span aria-hidden="true">02</span>
              <h2 id="policy-eligibility" tabIndex={-1}>누가 신청할 수 있나요?</h2>
            </div>
            <ReadablePolicyText value={policy.targetDescription} />
          </section>

          <section className="policy-info-section">
            <div className="policy-section-heading">
              <span aria-hidden="true">03</span>
              <h2 id="policy-application" tabIndex={-1}>어떻게 신청하나요?</h2>
            </div>
            <dl className="detail-list application-detail-list">
              <div><dt>신청 기간</dt><dd><ApplicationPeriodDisplay policy={policy} /></dd></div>
              {policy.applicationPeriod?.origin === "PROVIDER_REVIEW" && <div><dt>기간 확인 근거</dt><dd>제공기관 공식 공고 확인 · {policy.applicationPeriod.verifiedAt && new Date(policy.applicationPeriod.verifiedAt).toLocaleDateString("ko-KR", { timeZone: "Asia/Seoul" })}</dd></div>}
              <div><dt>신청방법</dt><ApplicationDetailValue label="신청방법" value={applicationMethodDescription(policy.applicationMethod)} /></div>
              <div><dt>필요서류</dt><ApplicationDetailValue label="필요서류" value={policy.requiredDocuments} /></div>
              <div><dt>제공기관</dt><dd>{policy.provider}</dd></div>
              <div><dt>공식 정보 수정일</dt><dd>{officialUpdateDate(policy.sourceUpdatedAt)}</dd></div>
            </dl>
          </section>
          <div className="detail-actions">
            {links.application && (
              <a className="primary-link" href={links.application.url} target="_blank" rel="noreferrer" title="새 창에서 열기">{links.application.label}</a>
            )}
            {links.source && (
              <a className={links.application ? "secondary-link" : "primary-link"} href={links.source.url} target="_blank" rel="noreferrer" title="새 창에서 열기">
                {links.source.label}
              </a>
            )}
          </div>
          {!links.source && <p className="empty-rule">
            공식 원문 링크를 확인하지 못했습니다. {policy.provider || "제공기관"} 안내 또는 <a href="https://plus.gov.kr/" target="_blank" rel="noreferrer">정부24 혜택 검색</a>에서 정책명을 확인해 주세요.
          </p>}
        </section>

        <aside className="detail-card rule-card">
          <h2 id="policy-comparison" tabIndex={-1}>내 조건과 비교할 항목</h2>
          {policy.rule ? <RuleTree node={policy.rule} /> : <p className="empty-rule">비교에 필요한 조건 정보가 부족합니다. 지원 대상과 신청 안내를 확인해 주세요.</p>}
          <Link className="text-link" href="/analysis">내 조건으로 전체 정책 분석 →</Link>
        </aside>
      </div>
    </main>
  );
}

