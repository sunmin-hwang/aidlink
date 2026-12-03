import Link from "next/link";
import { eligibilityLabel, simulationChangeLabel } from "../lib/policy-display";
import type { SimulationPolicyResult } from "../lib/types";

export function SimulationCard({ policy }: { policy: SimulationPolicyResult }) {
  return <article className={`change-card ${policy.changeStatus.toLowerCase()}`}>
    <div className="change-card-heading">
      <span className="change-status">{simulationChangeLabel(policy.changeStatus)}</span>
      <h3>{policy.policyName}</h3>
    </div>
    <div className="change-comparison">
      <dl><dt>변경 전</dt><dd>{eligibilityLabel(policy.current.eligibilityStatus)}</dd></dl>
      <span aria-hidden="true">→</span>
      <dl><dt>변경 후</dt><dd>{eligibilityLabel(policy.simulated.eligibilityStatus)}</dd></dl>
    </div>
    <Link className="change-policy-link" href={`/policies/${policy.policyId}`}>정책 자세히 보기 <span aria-hidden="true">↗</span></Link>
  </article>;
}
