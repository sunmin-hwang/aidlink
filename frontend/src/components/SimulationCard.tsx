import Link from "next/link";
import { conditionValueLabel, eligibilityLabel, evaluationLabel, simulationChangeLabel } from "../lib/policy-display";
import type { Analysis, Condition, SimulationPolicyResult } from "../lib/types";

function conditionKey(condition: Condition): string {
  return JSON.stringify([condition.field, condition.operator, condition.expectedValues, condition.description]);
}

function conditionCriterion(condition: Condition): string | undefined {
  const values = condition.expectedValues.map(value => conditionValueLabel(condition.field, value));
  const [first, second] = values;
  switch (condition.operator) {
    case "EQ": return first;
    case "NE": return `${first} 제외`;
    case "GT": return `${first} 초과`;
    case "GTE": return `${first} 이상`;
    case "LT": return `${first} 미만`;
    case "LTE": return `${first} 이하`;
    case "BETWEEN": return `${first} 이상 ~ ${second} 이하`;
    case "IN": return `${values.join(" · ")} 중 하나`;
    case "NOT_IN": return `${values.join(" · ")} 제외`;
    case "CONTAINS": return `${first} 포함`;
  }
}

function ComparisonSide({ label, analysis, changed }: { label: string; analysis: Analysis; changed: Condition[] }) {
  const issues = analysis.eligibilityStatus === "UNKNOWN"
    ? (analysis.conditions ?? []).filter(condition => condition.status === "UNKNOWN")
    : analysis.blockingConditions ?? [];
  const conditions = new Map(issues.map(condition => [conditionKey(condition), { condition, issue: true }]));
  changed.forEach(condition => {
    const key = conditionKey(condition);
    if (!conditions.has(key)) conditions.set(key, { condition, issue: false });
  });

  return <dl>
    <dt>{label}</dt>
    <dd>{eligibilityLabel(analysis.eligibilityStatus)}</dd>
    {conditions.size > 0 && <dd className="change-condition-details">
      <ul>{Array.from(conditions, ([key, { condition, issue }]) => {
        const manualReview = condition.field === "MANUAL_REVIEW";
        const criterion = conditionCriterion(condition);
        return <li key={key}>
          <strong>{conditionStatusLabel(condition, issue)} · {condition.description || "정책 자격 조건"}</strong>
          <p>{manualReview ? condition.message : `입력값 ${conditionValueLabel(condition.field, condition.actualValue)}${criterion ? ` · 기준 ${criterion}` : ""}`}</p>
        </li>;
      })}</ul>
    </dd>}
    {conditions.size === 0 && analysis.eligibilityStatus !== "ELIGIBLE" && analysis.guidance &&
      <dd className="change-condition-details"><p>{analysis.guidance}</p></dd>}
  </dl>;
}

function conditionStatusLabel(condition: Condition, issue: boolean): string {
  if (issue || condition.status === "PASS") return evaluationLabel(condition.status);
  return condition.status === "FAIL" ? "개별 조건 미충족" : "개별 조건 확인 필요";
}

export function SimulationCard({ policy }: { policy: SimulationPolicyResult }) {
  const { current, simulated } = policy;
  const beforeChanges: Condition[] = [];
  const afterChanges: Condition[] = [];
  // Both analyses flatten the same policy rule in traversal order.
  current.conditions?.forEach((before, index) => {
    const after = simulated.conditions?.[index];
    if (after && (before.status !== after.status || before.actualValue !== after.actualValue)) {
      beforeChanges.push(before);
      afterChanges.push(after);
    }
  });
  const statusLabel = policy.changeStatus === "LOST_ELIGIBILITY" && simulated.eligibilityStatus === "UNKNOWN"
    ? "변경 후 자격 확인 필요" : simulationChangeLabel(policy.changeStatus);

  return <article className={`change-card ${policy.changeStatus.toLowerCase()}`}>
    <div className="change-card-heading">
      <span className="change-status">{statusLabel}</span>
      <h3>{policy.policyName}</h3>
    </div>
    <div className="change-comparison">
      <ComparisonSide label="변경 전" analysis={current} changed={beforeChanges} />
      <span aria-hidden="true">→</span>
      <ComparisonSide label="변경 후" analysis={simulated} changed={afterChanges} />
    </div>
    <Link className="change-policy-link" href={`/policies/${policy.policyId}`}>정책 자세히 보기 <span aria-hidden="true">↗</span></Link>
  </article>;
}
