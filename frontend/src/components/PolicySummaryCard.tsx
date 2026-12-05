import Link from "next/link";
import type { ReactNode } from "react";
import { regionLabel, summarizePolicyText } from "../lib/policy-display";
import type { Policy } from "../lib/types";
import { ApplicationPeriodDisplay } from "./ApplicationPeriodDisplay";

export function PolicySummaryCard({ policy, actions, detailHref = `/policies/${policy.id}` }: {
  policy: Policy; actions?: ReactNode; detailHref?: string;
}) {
  return (
    <article className="catalog-card policy-summary-card">
      <div className="catalog-meta"><span>{policy.category}</span><span>{regionLabel(policy.regionCode)}</span></div>
      <h2><Link href={detailHref} aria-label={`${policy.name} 상세 보기`}>{policy.name}</Link></h2>
      <p className="catalog-description">{policy.description}</p>
      <div className="catalog-highlights">
        <div><span>지원 혜택</span><p>{summarizePolicyText(policy.supportContent)}</p></div>
        <div><span>신청 기간</span><ApplicationPeriodDisplay policy={policy} showNotice={false} /></div>
      </div>
      <div className="catalog-footer"><span>{policy.provider}</span><strong aria-hidden="true">자세히 보기 →</strong></div>
      {actions && <div className="policy-card-actions">{actions}</div>}
    </article>
  );
}
