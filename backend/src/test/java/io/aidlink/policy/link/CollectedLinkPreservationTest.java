package io.aidlink.policy.link;

import io.aidlink.collector.infrastructure.jpa.*;
import io.aidlink.collector.domain.*;
import io.aidlink.policy.infrastructure.jpa.*;
import io.aidlink.policy.domain.PolicyAnalysisStatus;
import io.aidlink.policy.application.PublicPolicyCache;
import io.aidlink.admin.application.AdminReviewQueue;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CollectedLinkPreservationTest {
    @Test void normalizedCollectionPreservesReviewedLinkAndDeadlineWhileFlaggingConflictingSource() {
        var entity=new PolicyEntity("GOV24:COLLECTION-PRESERVE","정책","기관","주거","NATIONWIDE","설명","대상","지원",null,null,"방문 신청","서류","https://agency.or.kr/apply","https://www.gov.kr/old",PolicyAnalysisStatus.RAW,null);
        ReflectionTestUtils.setField(entity,"id",99L);ReflectionTestUtils.setField(entity,"verifiedSourceUrl","https://agency.or.kr/policy");
        var verifiedAt=Instant.parse("2026-12-05T00:00:00Z");ReflectionTestUtils.setField(entity,"sourceLinkVerifiedAt",verifiedAt);
        entity.getSchedule().verify("2027.12.01 ~ 2027.12.20","https://agency.or.kr/policy","공식 신청 기간의 검수 근거입니다.","reviewer",verifiedAt);
        var policies=mock(PolicyJpaRepository.class);when(policies.findByExternalId(entity.getExternalId())).thenReturn(Optional.of(entity));when(policies.save(any())).thenAnswer(i->i.getArgument(0));
        var sources=mock(PolicySourceJpaRepository.class);when(sources.findBySourceAndExternalId(PolicySource.GOV24,"COLLECTION-PRESERVE")).thenReturn(Optional.of(new PolicySourceEntity(entity,PolicySource.GOV24,"COLLECTION-PRESERVE","https://www.gov.kr/old",verifiedAt)));
        var store=new JpaNormalizedPolicyStore(policies,sources,mock(PublicPolicyCache.class),mock(AdminReviewQueue.class));
        for(int day:List.of(20,25)) {
            var normalized=new NormalizedPolicy(entity.getExternalId(),PolicySource.GOV24,"COLLECTION-PRESERVE","정책","기관","주거","NATIONWIDE","설명","대상","지원",LocalDate.of(2027,12,1),LocalDate.of(2027,12,day),"방문 신청\n신청기한: 2027.12.01 ~ 2027.12."+day,"서류","https://agency.or.kr/apply","https://www.gov.kr/new",PolicyAnalysisStatus.RAW,verifiedAt);
            store.upsert(normalized,CollectionChangeType.UPDATED,verifiedAt.plusSeconds(day));
            assertThat(entity.getVerifiedSourceUrl()).isEqualTo("https://agency.or.kr/policy");
            assertThat(ReflectionTestUtils.getField(entity,"sourceLinkVerifiedAt")).isEqualTo(verifiedAt);
            assertThat(entity.getApplicationEnd()).isEqualTo(LocalDate.of(2027,12,20));
            assertThat(ReflectionTestUtils.getField(entity.getSchedule(),"verifiedAt")).isEqualTo(verifiedAt);
            assertThat(ReflectionTestUtils.getField(entity.getSchedule(),"reviewRequired")).isEqualTo(day!=20);
        }
    }
}
