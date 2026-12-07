package io.aidlink.briefing;

import io.aidlink.briefing.application.*;
import io.aidlink.eligibility.application.*;
import io.aidlink.eligibility.domain.*;
import io.aidlink.observability.AidLinkMetrics;
import io.aidlink.policy.application.PageResult;
import io.aidlink.policy.domain.*;
import io.aidlink.user.application.UserProfileService;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BriefingGeneratorTest {
    @Test void weeklySavedAndChangedCandidatesBypassRawSamplingWithoutPromotingEligibility() {
        var catalog=mock(EligibilityPolicyCatalog.class);
        var engine=new EligibilityService(new RuleEngine(new ConditionValueResolver()),new NearMissClassifier(),mock(AidLinkMetrics.class));
        when(catalog.findWithRules(any(),any())).thenReturn(List.of());
        when(catalog.findPage(any(),any(),anyList(),any(),anyInt(),anyInt(),any())).thenReturn(new PageResult<>(List.of(),0,0,100));
        var p=policy(400,PolicyAnalysisStatus.RAW,new ConditionRule(ConditionField.REGION,Operator.EQ,List.of("SEOUL"),"서울"),LocalDate.of(2026,12,9),"");
        var signals=List.of("저장한 정책","최근 7일 대상·신청 조건 변경 감지");
        var content=new BriefingGenerator(catalog,engine).generate(UserProfileService.emptyProfile(),Instant.parse("2026-12-05T00:00:00Z"),
            new WeeklyBriefingCandidates.Selection(List.of(p),Map.of(p.id(),signals),false));
        assertThat(content.items()).hasSize(1);
        assertThat(content.items().getFirst().reason()).contains("저장한 정책","조건 변경 감지","7일 이내 마감");
        assertThat(content.items().getFirst().status()).isEqualTo(EligibilityStatus.UNKNOWN);
    }
    @Test void draftsWithConcreteChecksSurviveTheLimitWithoutBeingPromoted() {
        var catalog=mock(EligibilityPolicyCatalog.class);
        var engine=new EligibilityService(new RuleEngine(new ConditionValueResolver()),new NearMissClassifier(),mock(AidLinkMetrics.class));
        var manual=new ConditionRule(ConditionField.MANUAL_REVIEW,Operator.REQUIRED,List.of(),"교육 방식과 단체 인원 확인");
        var known=new ConditionRule(ConditionField.REGION,Operator.EQ,List.of("SEOUL"),"서울 거주");
        when(catalog.findWithRules(any(),any())).thenReturn(List.of(
                policy(101,PolicyAnalysisStatus.REVIEW_REQUIRED,manual,null,""),
                policy(102,PolicyAnalysisStatus.AUTO_VALIDATED,manual,null,""),
                policy(103,PolicyAnalysisStatus.HUMAN_VERIFIED,manual,null,""),
                policy(104,PolicyAnalysisStatus.AUTO_VALIDATED,known,null,""),
                policy(105,PolicyAnalysisStatus.RAW,manual,null,"")));
        var raw=java.util.stream.LongStream.rangeClosed(1,25)
                .mapToObj(id->policy(id,PolicyAnalysisStatus.RAW,null,LocalDate.of(2026,11,28),"")).toList();
        when(catalog.findPage(any(),any(),anyList(),any(),anyInt(),anyInt(),any()))
                .thenReturn(new PageResult<>(raw,25,0,100));
        var profile=new io.aidlink.user.domain.UserProfile(null,"SEOUL",null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null);
        var result=new BriefingGenerator(catalog,engine).generate(profile,Instant.parse("2026-11-27T00:00:00Z"));
        assertThat(result.items()).hasSize(5);
        assertThat(result.items().subList(0,4)).extracting(BriefingContent.Item::policyId)
                .containsExactly(104L,103L,102L,101L);
        var draft=result.items().get(3);
        assertThat(draft.status()).isEqualTo(EligibilityStatus.UNKNOWN);
        assertThat(draft.analysisStatus()).isEqualTo(PolicyAnalysisStatus.REVIEW_REQUIRED);
        assertThat(draft.checkConditions()).anyMatch(s->s.contains("교육 방식과 단체 인원 확인"));
        assertThat(result.items()).extracting(BriefingContent.Item::policyId).doesNotContain(105L);
        assertThat(result.evaluatedCount()).isEqualTo(30);
    }

    @Test void conservativeStatusDeadlineFilteringOrderingAndSafeLinks() {
        var catalog=mock(EligibilityPolicyCatalog.class);
        var engine = new EligibilityService(new RuleEngine(new ConditionValueResolver()),new NearMissClassifier(),mock(AidLinkMetrics.class));
        var rule=new ConditionRule(ConditionField.REGION,Operator.EQ,List.of("SEOUL"),"서울 거주");
        var raw=policy(1,PolicyAnalysisStatus.RAW,rule,LocalDate.of(2026,12,31),"javascript:alert(1)");
        var reviewed=policy(2,PolicyAnalysisStatus.HUMAN_VERIFIED,
                new OrRule(List.of(rule, new ConditionRule(ConditionField.AGE,Operator.GTE,List.of("19"),"만 19세 이상"))),
                LocalDate.of(2026,12,31),"https://agency.go.kr/policy");
        var expired=policy(3,PolicyAnalysisStatus.HUMAN_VERIFIED,rule,LocalDate.of(2026,11,25),"https://agency.go.kr/policy");
        when(catalog.findWithRules(any(),any())).thenReturn(List.of(raw,reviewed,expired));
        when(catalog.findPage(any(),any(),anyList(),any(),anyInt(),anyInt(),any())).thenReturn(new PageResult<>(List.of(),0,0,100));
        var profile=new io.aidlink.user.domain.UserProfile(null,"SEOUL",null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null);
        var content=new BriefingGenerator(catalog,engine).generate(profile,Instant.parse("2026-11-25T16:00:00Z"));
        assertThat(content.evaluationDate()).isEqualTo(LocalDate.of(2026,11,26));
        assertThat(content.items()).extracting(BriefingContent.Item::policyId).containsExactly(2L,1L);
        assertThat(content.items().getFirst().status()).isEqualTo(EligibilityStatus.ELIGIBLE);
        assertThat(content.items().getFirst().checkConditions()).isEmpty();
        var details = content.items().getFirst().applicationDetails();
        assertThat(details.matches()).containsExactly("서울 거주");
        assertThat(details.target()).isEqualTo("대상");
        assertThat(details.support()).isEqualTo("지원");
        assertThat(details.method()).isEqualTo("온라인 신청");
        assertThat(details.documents()).isEqualTo("서류");
        assertThat(content.items().getLast().status()).isEqualTo(EligibilityStatus.UNKNOWN);
        assertThat(content.items().getLast().applicationDetails().matches()).isEmpty();
        assertThat(content.items().getLast().sourceUrl()).isEmpty();
        assertThat(content.items().getLast().checkConditions()).isNotEmpty();
    }

    @Test void noCandidatesProducesSuccessfulEmptyContentAndMissingValuesStayUnknown() {
        var catalog=mock(EligibilityPolicyCatalog.class);
        var engine=new EligibilityService(new RuleEngine(new ConditionValueResolver()),new NearMissClassifier(),mock(AidLinkMetrics.class));
        when(catalog.findWithRules(any(),any())).thenReturn(List.of());
        when(catalog.findPage(any(),any(),anyList(),any(),anyInt(),anyInt(),any())).thenReturn(new PageResult<>(List.of(),0,0,100));
        var generator=new BriefingGenerator(catalog,engine);
        assertThat(generator.generate(UserProfileService.emptyProfile(),Instant.now()).items()).isEmpty();
        var policy=policy(1,PolicyAnalysisStatus.HUMAN_VERIFIED,new ConditionRule(ConditionField.REGION,Operator.EQ,List.of("SEOUL"),"서울 거주"),null,"");
        when(catalog.findWithRules(any(),any())).thenReturn(List.of(policy));
        assertThat(generator.generate(UserProfileService.emptyProfile(),Instant.now()).items().getFirst().status()).isEqualTo(EligibilityStatus.UNKNOWN);
    }

    @Test void reportsFourStatusesAndKeepsOneSavedMismatchAheadOfGenericUnknowns() {
        var catalog = mock(EligibilityPolicyCatalog.class);
        var engine = new EligibilityService(new RuleEngine(new ConditionValueResolver()),
                new NearMissClassifier(), mock(AidLinkMetrics.class));
        var profile = new io.aidlink.user.domain.UserProfile(LocalDate.of(2000, 1, 1), "SEOUL", null, null,
                java.math.BigDecimal.valueOf(3000), null, null, null, 1, null, null, null, null, null, null, null, null, null);
        var age = new ConditionRule(ConditionField.AGE, Operator.GTE, List.of("19"), "만 19세 이상");
        var city = new ConditionRule(ConditionField.REGION, Operator.EQ, List.of("SEOUL"), "서울 거주");
        var household = new ConditionRule(ConditionField.HOUSEHOLD_SIZE, Operator.EQ, List.of("1"), "1인 가구");
        var income = new ConditionRule(ConditionField.PERSONAL_INCOME, Operator.LTE, List.of("2000"), "소득 기준");
        var mismatch = new ConditionRule(ConditionField.AGE, Operator.GTE, List.of("65"), "만 65세 이상");
        var eligible = policy(1, PolicyAnalysisStatus.HUMAN_VERIFIED, age, null, "");
        var near = policy(2, PolicyAnalysisStatus.HUMAN_VERIFIED, new AndRule(List.of(age, city, household, income)), null, "");
        var saved = policy(3, PolicyAnalysisStatus.HUMAN_VERIFIED, mismatch, null, "");
        var unsaved = policy(4, PolicyAnalysisStatus.HUMAN_VERIFIED, mismatch, null, "");
        var draft = policy(5, PolicyAnalysisStatus.REVIEW_REQUIRED, age, null, "");
        when(catalog.findWithRules(any(), any())).thenReturn(List.of(eligible, near, saved, unsaved, draft));
        var raw = java.util.stream.LongStream.rangeClosed(10, 15)
                .mapToObj(id -> policy(id, PolicyAnalysisStatus.RAW, null, null, "")).toList();
        when(catalog.findPage(any(), any(), anyList(), any(), anyInt(), anyInt(), any()))
                .thenReturn(new PageResult<>(raw, raw.size(), 0, 100));
        assertThat(engine.analyzeVerified(draft, profile, LocalDate.of(2026, 12, 6)).eligibilityStatus()).isEqualTo(EligibilityStatus.UNKNOWN);
        var weekly = new WeeklyBriefingCandidates.Selection(List.of(saved), Map.of(saved.id(), List.of("저장한 정책")), false);
        var report = new BriefingGenerator(catalog, engine).generate(profile, Instant.parse("2026-12-06T00:00:00Z"), weekly);

        assertThat(report.items()).extracting(BriefingContent.Item::status).containsExactly(
                EligibilityStatus.ELIGIBLE, EligibilityStatus.NEAR_MISS, EligibilityStatus.UNKNOWN,
                EligibilityStatus.UNKNOWN, EligibilityStatus.NOT_ELIGIBLE);
        assertThat(report.items().getLast().policyId()).isEqualTo(saved.id());
        assertThat(report.items()).extracting(BriefingContent.Item::policyId).doesNotContain(unsaved.id());
    }

    private Policy policy(long id,PolicyAnalysisStatus status,RuleNode rule,LocalDate end,String source) {
        return new Policy(id,"BRIEFING-TEST:"+id,"정책"+id,"기관","주거","SEOUL","설명","대상","지원",null,end,"온라인 신청","서류","https://agency.go.kr/apply",source,null,status,rule);
    }

    @Test void unknownResultOnlyExplainsTheRelevantOrBranch() {
        var catalog=mock(EligibilityPolicyCatalog.class);
        var engine=new EligibilityService(new RuleEngine(new ConditionValueResolver()),new NearMissClassifier(),mock(AidLinkMetrics.class));
        var rule=new AndRule(List.of(
                new ConditionRule(ConditionField.PERSONAL_INCOME,Operator.LTE,List.of("3000000"),"개인소득 확인"),
                new OrRule(List.of(new ConditionRule(ConditionField.REGION,Operator.EQ,List.of("SEOUL"),"서울 거주"),
                        new ConditionRule(ConditionField.REGION,Operator.EQ,List.of("GYEONGGI"),"사용하지 않은 경기 조건")))));
        when(catalog.findWithRules(any(),any())).thenReturn(List.of(policy(1,PolicyAnalysisStatus.HUMAN_VERIFIED,rule,null,"")));
        when(catalog.findPage(any(),any(),anyList(),any(),anyInt(),anyInt(),any())).thenReturn(new PageResult<>(List.of(),0,0,100));
        var profile=new io.aidlink.user.domain.UserProfile(null,"SEOUL",null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null);
        var item=new BriefingGenerator(catalog,engine).generate(profile,Instant.now()).items().getFirst();
        assertThat(item.status()).isEqualTo(EligibilityStatus.UNKNOWN);
        assertThat(item.checkConditions()).anyMatch(s->s.contains("개인소득 확인")).noneMatch(s->s.contains("사용하지 않은 경기 조건"));
    }

    @Test void limitsReportSizeAndDisclosesUnstructuredCandidateLimit() {
        var catalog=mock(EligibilityPolicyCatalog.class);
        var engine=new EligibilityService(new RuleEngine(new ConditionValueResolver()),new NearMissClassifier(),mock(AidLinkMetrics.class));
        var rule=new ConditionRule(ConditionField.REGION,Operator.EQ,List.of("SEOUL"),"서울 거주");
        var candidates=java.util.stream.LongStream.rangeClosed(1,25).mapToObj(id->policy(id,PolicyAnalysisStatus.HUMAN_VERIFIED,rule,null,"")).toList();
        when(catalog.findWithRules(any(),any())).thenReturn(candidates);
        when(catalog.findPage(any(),any(),anyList(),any(),anyInt(),anyInt(),any()))
                .thenReturn(new PageResult<>(List.of(policy(1000,PolicyAnalysisStatus.RAW,null,null,"")),500,0,100));
        var content=new BriefingGenerator(catalog,engine).generate(UserProfileService.emptyProfile(),Instant.now());
        assertThat(content.items()).hasSize(5);
        assertThat(content.guidance()).contains("최대 5개");
        assertThat(content.evaluatedCount()).isEqualTo(26);
        assertThat(content.candidateLimitReached()).isTrue();
    }
}
