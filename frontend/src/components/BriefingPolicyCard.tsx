import Link from "next/link";
import { ApplicationPeriodDisplay } from "./ApplicationPeriodDisplay";
import { briefingStatusLabel, type BriefingItem } from "../lib/briefing-display";

function sourceText(value?: string | null) {
  const text = value?.trim();
  return text === "정보 없음" ? undefined : text;
}

export function BriefingPolicyCard({ item, index }: { item: BriefingItem; index: number }) {
  const details = item.applicationDetails;
  const matches = details?.matches ?? [];
  const changes = details?.changes ?? [];
  const signals = details?.selectionSignals ?? [];
  const target = sourceText(details?.target)?.replace(/^지원대상\s*:\s*/, "");
  const method = sourceText(details?.method);
  const documents = sourceText(details?.documents);

  return <article className="briefing-item">
    <div className="briefing-item-meta"><span className="briefing-item-index">{String(index + 1).padStart(2, "0")}</span><span>{item.category}</span><strong className={`briefing-status ${item.status.toLowerCase()}`}>{briefingStatusLabel[item.status] ?? "확인 필요"}</strong></div>
    <h3><Link href={`/policies/${item.policyId}`}>{item.name}</Link></h3>
    <p className="briefing-provider">{item.provider}</p>
    {signals.length > 0 && <p className="briefing-signals">{signals.join(" · ")}</p>}
    {matches.length > 0 && <section className="briefing-evidence">
      <h4>내 프로필이 충족한 조건</h4>
      <ul>{matches.map((match) => <li key={match}>{match}</li>)}</ul>
    </section>}
    {matches.length === 0 && signals.length === 0 && changes.length === 0 &&
      <p>{item.reason.replace("현재 구조화된 자격조건", "확인된 자격조건")}</p>}
    {changes.length > 0 && <section className="briefing-evidence">
      <h4>최근 7일에 확인한 변경</h4>
      <ul>{changes.map((change, i) => <li key={`${i}-${change}`}>{change}</li>)}</ul>
    </section>}
    {target && <dl className="briefing-period"><dt>지원 대상</dt><dd>{target}</dd></dl>}
    {item.checkConditions.length > 0 && <section className="briefing-conditions" aria-label="확인할 조건"><h4>확인할 조건</h4><ul>{item.checkConditions.map((condition, i) => <li key={`${i}-${condition}`}>{condition.replace("자격조건의 구조화·검증이 충분하지 않습니다.", "자격조건을 추가로 확인해야 합니다.")}</li>)}</ul></section>}
    <dl className="briefing-period"><dt>신청 기간</dt><dd><ApplicationPeriodDisplay policy={item} /></dd></dl>
    {details && <details className="briefing-application">
      <summary>신청 방법과 제출 서류</summary>
      <dl className="briefing-period">
        <dt>신청 방법</dt><dd>{method || "공식 원문이나 담당 기관에서 확인해 주세요."}</dd>
        <dt>제출 서류</dt><dd>{documents || "공고에 서류 안내가 없습니다. 신청 전에 담당 기관에 확인해 주세요."}</dd>
      </dl>
    </details>}
    <div className="briefing-links">
      {item.sourceUrl ? <a href={item.sourceUrl} target="_blank" rel="noopener noreferrer">공식 원문 <span aria-hidden="true">↗</span></a> : <span className="briefing-source-missing">공식 원문 링크 확인 필요</span>}
      {item.applicationUrl && <a href={item.applicationUrl} target="_blank" rel="noopener noreferrer">신청 안내 <span aria-hidden="true">↗</span></a>}
    </div>
  </article>;
}
