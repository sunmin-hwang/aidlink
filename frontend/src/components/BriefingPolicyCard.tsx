import Link from "next/link";
import { ApplicationPeriodDisplay } from "./ApplicationPeriodDisplay";
import { briefingStatusLabel, type BriefingItem } from "../lib/briefing-display";

export function BriefingPolicyCard({ item, index }: { item: BriefingItem; index: number }) {
  return <article className="briefing-item">
    <div className="briefing-item-meta"><span className="briefing-item-index">{String(index + 1).padStart(2, "0")}</span><span>{item.category}</span><strong className={`briefing-status ${item.status.toLowerCase()}`}>{briefingStatusLabel[item.status] ?? "확인 필요"}</strong></div>
    <h3><Link href={`/policies/${item.policyId}`}>{item.name}</Link></h3>
    <p className="briefing-provider">{item.provider}</p>
    <p>{item.reason.replace("현재 구조화된 자격조건", "확인된 자격조건")}</p>
    {item.checkConditions.length > 0 && <section className="briefing-conditions" aria-label="확인할 조건"><h4>확인할 조건</h4><ul>{item.checkConditions.map((condition, i) => <li key={`${i}-${condition}`}>{condition.replace("자격조건의 구조화·검증이 충분하지 않습니다.", "자격조건을 추가로 확인해야 합니다.")}</li>)}</ul></section>}
    <dl className="briefing-period"><dt>신청 기간</dt><dd><ApplicationPeriodDisplay policy={item} /></dd></dl>
    <div className="briefing-links">
      {item.sourceUrl ? <a href={item.sourceUrl} target="_blank" rel="noopener noreferrer">공식 원문 <span aria-hidden="true">↗</span></a> : <span className="briefing-source-missing">공식 원문 링크 확인 필요</span>}
      {item.applicationUrl && <a href={item.applicationUrl} target="_blank" rel="noopener noreferrer">신청 안내 <span aria-hidden="true">↗</span></a>}
    </div>
  </article>;
}
