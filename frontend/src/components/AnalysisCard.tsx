import Link from "next/link";
import {
  eligibilityGuidance,
  eligibilityLabel,
  evaluationLabel,
} from "../lib/policy-display";
import type { Analysis, EvaluationStatus } from "../lib/types";

const conditionIcon: Record<EvaluationStatus, string> = {
  PASS: "✓",
  FAIL: "×",
  UNKNOWN: "?",
};

export function AnalysisCard({ analysis, open = false }: { analysis: Analysis; open?: boolean }) {
  const sourceCheckOnly = analysis.eligibilityStatus === "UNKNOWN"
    && analysis.conditions.length === 1
    && analysis.conditions[0].field === "MANUAL_REVIEW"
    && analysis.conditions[0].description === "구조화된 자격조건이 아직 없습니다.";
  return (
    <details className="policy-card" open={open}>
      <summary>
        <div>
          <span className="category">{analysis.category}</span>
          <h3>{analysis.policyName}</h3>
          <p>{analysis.provider}</p>
        </div>
        <span className={`status-pill ${analysis.eligibilityStatus.toLowerCase()}`}>
          {eligibilityLabel(analysis.eligibilityStatus)}
        </span>
      </summary>
      <div className="policy-detail">
        <p className="guidance">{sourceCheckOnly ? "신청 가능 여부를 판단하기 어렵습니다. 공식 안내에서 조건을 확인해 주세요." : eligibilityGuidance(analysis.eligibilityStatus)}</p>
        {analysis.blockingConditions.length > 0 && (
          <p className="blocking-copy">
            우선 확인할 조건 {analysis.blockingConditions.length}개
          </p>
        )}
        {!sourceCheckOnly && <ul>
          {analysis.conditions.map((condition, index) => (
            <li className={condition.status.toLowerCase()} key={`${condition.field}-${index}`}>
              <span aria-hidden="true" className="condition-icon">{conditionIcon[condition.status]}</span>
              <div>
                <strong>{condition.description}</strong>
                <small>{evaluationLabel(condition.status)} · {condition.message}</small>
              </div>
            </li>
          ))}
        </ul>}
        <Link className="text-link analysis-policy-link" href={`/policies/${analysis.policyId}`}>정책 상세 보기 →</Link>
      </div>
    </details>
  );
}
