package io.aidlink.policy.link;

import io.aidlink.policy.domain.PolicyAnalysisStatus;
import io.aidlink.policy.infrastructure.jpa.*;
import io.aidlink.user.application.AccountLifecycleService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties={"aidlink.redis.enabled=false","aidlink.links.scheduling-enabled=false","aidlink.collector.gov24.scheduling-enabled=false"})
@ActiveProfiles("postgres")
@Transactional
@EnabledIfEnvironmentVariable(named="AIDLINK_LINK_SCHEDULE_DB_TEST",matches="true")
class PolicyLinkSchedulePostgresTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired PolicyJpaRepository policies;
    @Autowired PolicyLinkService service;
    @MockitoBean PolicyLinkInspector inspector;
    @MockitoBean(name="taskScheduler") TaskScheduler scheduler;
    @MockitoBean AccountLifecycleService lifecycle;
    private long fixture(String suffix) {
        return policies.saveAndFlush(new PolicyEntity("LINK-SCHEDULE-IT:"+suffix,"예약점검시험 "+suffix,"시험기관","생활안정","NATIONWIDE",
                "설명","대상","지원",null,null,"상시신청","서류","https://official.or.kr/apply","https://official.or.kr/raw",PolicyAnalysisStatus.RAW,null)).getId();
    }
    @Test void scheduledChecksOnlyApprovedDueActiveSourcesAndNeverPublishUnreviewedCandidates() {
        when(lifecycle.available()).thenReturn(true);
        when(inspector.inspect(anyString(),anyString())).thenAnswer(inv -> new LinkCheckResult(LinkCheckResult.Status.CONTENT_MATCH,inv.getArgument(0),200,"본문 일치"));
        long approved=fixture("approved"),unreviewed=fixture("unreviewed"),future=fixture("future"),archived=fixture("archived");
        jdbc.update("UPDATE policy SET verified_source_url='https://official.or.kr/reviewed',source_link_next_check_at=NULL WHERE id IN (?,?,?)",approved,future,archived);
        jdbc.update("UPDATE policy SET source_link_next_check_at=now()+interval '7 days' WHERE id=?",future);
        jdbc.update("UPDATE policy SET lifecycle_status='ARCHIVED',archived_at=now() WHERE id=?",archived);
        jdbc.update("UPDATE policy SET source_link_checked_url='https://official.or.kr/candidate',source_link_status='CONTENT_MATCH' WHERE id=?",unreviewed);
        int due=jdbc.queryForObject("SELECT count(*) FROM policy WHERE lifecycle_status='ACTIVE' AND nullif(btrim(verified_source_url),'') IS NOT NULL AND (source_link_next_check_at IS NULL OR source_link_next_check_at<=now())",Integer.class);
        assertThat(due).isLessThanOrEqualTo(50);
        new PolicyLinkScheduler(service,50).check();
        verify(inspector,times(due)).inspect(anyString(),anyString());
        assertThat(service.get(approved).status()).isEqualTo("CONTENT_MATCH");
        assertThat(service.get(approved).nextCheckAt()).isAfter(service.get(approved).checkedAt());
        for(long id:new long[]{unreviewed,future,archived}) assertThat(service.get(id).checkedAt()).isNull();
        assertThat(service.get(unreviewed).verifiedSourceUrl()).isNull();
        assertThat(service.checkDue(50)).containsEntry("checked",0);
        assertThatThrownBy(()->service.checkDue(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->service.checkDue(51)).isInstanceOf(IllegalArgumentException.class);
    }
}
