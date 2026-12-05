package io.aidlink.briefing.application;

import io.aidlink.eligibility.application.*;
import io.aidlink.eligibility.domain.*;
import io.aidlink.policy.application.PublicPolicyLink;
import io.aidlink.policy.domain.*;
import io.aidlink.policy.period.ApplicationWindow;
import io.aidlink.user.domain.UserProfile;
import org.springframework.stereotype.Component;
import java.time.*;
import java.util.*;

@Component
public class BriefingGenerator {
    private final EligibilityPolicyCatalog policies;
    private final EligibilityService eligibility;

    public BriefingGenerator(EligibilityPolicyCatalog policies, EligibilityService eligibility) {
        this.policies = policies;
        this.eligibility = eligibility;
    }

    public BriefingContent generate(UserProfile profile, Instant now) {
        return generate(profile,now,new WeeklyBriefingCandidates.Selection(List.of(),Map.of(),false));
    }

    public BriefingContent generate(UserProfile profile, Instant now, WeeklyBriefingCandidates.Selection weekly) {
        var localNow = LocalDateTime.ofInstant(now, ZoneId.of("Asia/Seoul"));
        // Evaluate structured candidates, then a bounded sample of unstructured candidates.
        var candidates = new LinkedHashMap<Long, Policy>();
        policies.findWithRules(null, profile.regionCode()).forEach(p -> candidates.put(p.id(), p));
        var unstructured = policies.findPage(null, profile.regionCode(), List.of(),
                EligibilityRulePresence.WITHOUT, 0, 100, EligibilityPolicySort.DEADLINE);
        unstructured.content().forEach(p -> candidates.put(p.id(), p));
        weekly.policies().forEach(p -> candidates.put(p.id(),p));
        var available = candidates.values().stream()
                .filter(p -> p.lifecycleStatus() == PolicyLifecycleStatus.ACTIVE)
                .filter(p -> !window(p).expired(localNow))
                .toList();
        var items = available.stream().map(p -> item(p, profile, localNow.toLocalDate(),weekly.signals().getOrDefault(p.id(),List.of())))
                .filter(p -> p.status() != EligibilityStatus.NOT_ELIGIBLE || weekly.signals().getOrDefault(p.policyId(),List.of()).contains("저장한 정책"))
                .sorted(Comparator.comparingInt((BriefingContent.Item p) -> rank(p.status()))
                        .thenComparingInt(p -> evidenceRank(candidates.get(p.policyId())))
                        .thenComparingInt(p -> signalRank(candidates.get(p.policyId()),weekly.signals().getOrDefault(p.policyId(),List.of()),localNow.toLocalDate()))
                        .thenComparing(BriefingContent.Item::applicationEnd, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(BriefingContent.Item::name)
                        .thenComparingLong(BriefingContent.Item::policyId))
                .limit(5).toList();
        return new BriefingContent(localNow.toLocalDate(), profile.regionCode(), available.size(),
                weekly.limited() || unstructured.totalElements() > unstructured.content().size(),
                "저장한 프로필·저장 정책과 최근 7일 수집 이력 기준으로 선별한 최대 5개 정책입니다. 신규 수집은 제도 신설을 뜻하지 않습니다. 최종 자격과 접수 일정은 공식 기관에서 확인해 주세요.", items);
    }

    private BriefingContent.Item item(Policy p, UserProfile profile, LocalDate date,List<String> signals) {
        var result = eligibility.analyze(p, profile, date);
        boolean trusted = p.rule() != null && (p.analysisStatus() == PolicyAnalysisStatus.HUMAN_VERIFIED
                || p.analysisStatus() == PolicyAnalysisStatus.AUTO_VALIDATED);
        var status = trusted ? result.eligibilityStatus() : EligibilityStatus.UNKNOWN;
        var checks = new ArrayList<String>();
        if (!trusted) checks.add("자격조건의 구조화·검증이 충분하지 않습니다. 공식 대상 조건을 직접 확인해 주세요.");
        eligibility.relevantConditions(p, profile, date).stream().filter(c -> result.ruleStatus() != EvaluationStatus.PASS)
                .filter(c -> c.status() != EvaluationStatus.PASS)
                .map(c -> (c.description() == null ? "확인할 조건" : c.description()) + ": " + c.message())
                .distinct().forEach(checks::add);
        if (p.applicationPeriod().reviewRequired()) checks.add("신청기간이 변경되어 재확인이 필요합니다.");
        if (p.applicationPeriod().kind() == ApplicationWindow.Kind.UNKNOWN) checks.add("확정된 신청기간이 없습니다. 공식 공고를 확인해 주세요.");
        String reason = switch (status) {
            case ELIGIBLE -> "저장한 프로필이 현재 구조화된 자격조건을 충족합니다. 최종 심사는 기관에서 진행합니다.";
            case NEAR_MISS -> "일부 조건을 충족하지 못했습니다. 부족 조건과 공식 예외를 확인해 주세요.";
            case UNKNOWN -> "추가 확인이 필요한 정책입니다. 현재 정보만으로 신청 가능 여부를 확정할 수 없습니다.";
            case NOT_ELIGIBLE -> "현재 입력 조건으로는 대상이 아닙니다.";
        };
        var labels=new ArrayList<>(signals);
        if(closingSoon(p,date))labels.add("7일 이내 마감");
        if(!labels.isEmpty())reason=String.join(" · ",labels)+". "+reason;
        return new BriefingContent.Item(p.id(), p.name(), p.provider(), p.category(), status,
                p.analysisStatus(), reason, List.copyOf(checks), p.applicationStart(), p.applicationEnd(),
                p.applicationPeriod(), PublicPolicyLink.usableUrl(p.sourceUrl()), PublicPolicyLink.usableUrl(p.applicationUrl()));
    }

    private int signalRank(Policy policy,List<String> signals,LocalDate date) {
        if(signals.contains("저장한 정책"))return 0;
        if(signals.contains("최근 7일 대상·신청 조건 변경 감지"))return 1;
        if(closingSoon(policy,date))return 2;
        if(signals.contains("최근 7일 신규 수집"))return 3;
        return 4;
    }

    private boolean closingSoon(Policy p,LocalDate date) {
        return !p.applicationPeriod().reviewRequired() && p.applicationEnd()!=null
                && p.applicationPeriod().kind()==ApplicationWindow.Kind.FIXED
                && !p.applicationEnd().isBefore(date) && !p.applicationEnd().isAfter(date.plusDays(7));
    }

    private ApplicationWindow window(Policy p) {
        var period = p.applicationPeriod();
        // A stale reviewed deadline must not silently discard a policy awaiting review.
        if (period.reviewRequired()) return ApplicationWindow.unknown();
        return new ApplicationWindow(period.kind(), p.applicationStart(), p.applicationEnd(), period.startTime(), period.endTime());
    }

    private int rank(EligibilityStatus status) {
        return switch (status) { case ELIGIBLE -> 0; case NEAR_MISS -> 1; case UNKNOWN -> 2; case NOT_ELIGIBLE -> 3; };
    }

    private int evidenceRank(Policy policy) {
        if (policy.rule() == null) return 3;
        return switch (policy.analysisStatus()) {
            case HUMAN_VERIFIED -> 0;
            case AUTO_VALIDATED -> 1;
            case REVIEW_REQUIRED, AI_PARSED -> 2;
            case RAW -> 3;
        };
    }
}
