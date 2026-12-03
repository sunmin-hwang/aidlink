import { applicationPeriod, applicationPeriodNotice, type ApplicationPeriodInput } from "../lib/policy-display";

export function ApplicationPeriodDisplay({ policy, showNotice = true }: { policy: ApplicationPeriodInput; showNotice?: boolean }) {
  const notice = showNotice ? applicationPeriodNotice(policy) : null;
  return (
    <span className="application-period-display">
      <span className="application-period-label">{applicationPeriod(policy)}</span>
      {notice && <small className="application-period-notice">{notice}</small>}
    </span>
  );
}
