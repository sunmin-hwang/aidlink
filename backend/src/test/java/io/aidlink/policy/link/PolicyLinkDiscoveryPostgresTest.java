package io.aidlink.policy.link;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.aidlink.policy.application.PublicPolicyCache;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Uses only its UUID policy; no app context, scheduler or table-wide cleanup. */
@EnabledIfEnvironmentVariable(named="AIDLINK_DISCOVERY_DB_TEST",matches="true")
class PolicyLinkDiscoveryPostgresTest {
    JdbcTemplate jdbc;PolicyLinkService links;PolicyLinkDiscoveryService service;OfficialLinkExplorerTest.Http http;
    long id;String external;final String root="https://agency.or.kr/",url=root+"detail?id=ABCD1234";
    @BeforeAll static void migrate(){org.flywaydb.core.Flyway.configure().dataSource(System.getenv("AIDLINK_DB_URL"),System.getenv("AIDLINK_DB_USERNAME"),System.getenv("AIDLINK_DB_PASSWORD")).load().migrate();}
    @BeforeEach void setup(){
        jdbc=new JdbcTemplate(new DriverManagerDataSource(System.getenv("AIDLINK_DB_URL"),System.getenv("AIDLINK_DB_USERNAME"),System.getenv("AIDLINK_DB_PASSWORD")));
        external="DISCOVERY:"+UUID.randomUUID();
        id=jdbc.queryForObject("INSERT INTO policy(external_id,name,provider,category,region_code,description,target_description,support_content,application_method,application_url,source_url,analysis_status) VALUES(?,'청년 월세 지원',?,'주거','SEOUL','설명','청년','월세','신청',?,'https://plus.gov.kr/portal/benefitV2/benefitTotalSrvcList/benefitSrvcDtl?svcId=X','RAW') RETURNING id",Long.class,external,external,root);
        http=new OfficialLinkExplorerTest.Http();http.pages.put(root,"<title>기관</title><a href='/detail?id=ABCD1234'>청년 월세 지원</a>");http.pages.put(url,"<h1>청년 월세 지원</h1><p>지원대상 청년 신청방법 방문</p>");
        links=new PolicyLinkService(jdbc,http,mock(PublicPolicyCache.class),mock(Gov24BrowserReceipts.class));
        service=new PolicyLinkDiscoveryService(jdbc,links,OfficialLinkExplorerTest.explorer(http),new ObjectMapper(),new DataSourceTransactionManager(jdbc.getDataSource()));
    }
    @AfterEach void clean(){if(id!=0)jdbc.update("DELETE FROM policy WHERE id=? AND external_id=?",id,external);}
    PolicyLinkDiscoveryService.Candidate candidate(){return service.history(id).candidates().getFirst();}
    @Test void discoveryPersistsEvidenceButOnlyReviewedFreshSamePolicyCandidatePublishes(){
        var run=service.discover(id,"fixture-admin");assertThat(run.status()).isEqualTo("COMPLETED");
        var c=candidate();assertThat(c.checkStatus()).isEqualTo("CONTENT_MATCH");assertThat(c.excerpt()).contains("지원대상");
        assertThat(links.get(id).verifiedSourceUrl()).isNull();assertThat(links.get(id).checkedAt()).isNull();
        assertThat(service.events(id,run.id()).get("events")).isInstanceOf(List.class);
        var approved=service.approve(id,c.id(),"제공기관 정책명과 지원 대상 청년 및 방문 신청 절차를 직접 확인했습니다.","fixture-admin");
        assertThat(approved.reviewStatus()).isEqualTo("APPROVED");assertThat(links.get(id).verifiedSourceUrl()).isEqualTo(url);
        assertThat(links.get(id).reviewedBy()).isEqualTo("fixture-admin");assertThat(links.get(id).sourceUrl()).contains("plus.gov.kr");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM policy_link_discovery_event WHERE run_id=? AND kind='APPROVE'",Integer.class,run.id())).isEqualTo(1);
        assertThatThrownBy(()->service.approve(id,c.id(),"제공기관 정책명과 지원 대상 청년 및 방문 신청 절차를 직접 확인했습니다.","fixture-admin")).isInstanceOf(ResponseStatusException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM policy_link_discovery_event WHERE run_id=? AND kind='APPROVE'",Integer.class,run.id())).isEqualTo(1);
    }
    @Test void cooldownDeduplicatesAndFailureBackoffDoesNotModifyExistingMapping(){
        var first=service.discover(id,"fixture-admin");int requests=http.requested.size();
        assertThat(service.discover(id,"fixture-admin").id()).isEqualTo(first.id());assertThat(http.requested).hasSize(requests);
        assertThat(links.get(id).verifiedSourceUrl()).isNull();
        jdbc.update("UPDATE policy SET application_url='' WHERE id=?",id);
        jdbc.update("UPDATE policy_link_discovery_run SET started_at=now()-interval '2 days',next_attempt_at=now()-interval '1 minute' WHERE id=?",first.id());
        var failed=service.discover(id,"fixture-admin");assertThat(failed.status()).isEqualTo("NO_MATCH");assertThat(failed.requestCount()).isZero();
        assertThat(failed.nextAttemptAt()).isAfter(failed.startedAt().plusSeconds(23*3600));
    }
    @Test void staleChecksChangedSourceAndDifferentPolicyCandidatesCannotBeApproved(){
        service.discover(id,"fixture-admin");var c=candidate();
        assertThatThrownBy(()->service.approve(id+1,c.id(),"제공기관 정책명 대상 및 신청 절차를 직접 확인했습니다.","admin")).isInstanceOf(ResponseStatusException.class);
        jdbc.update("UPDATE policy_link_discovery_candidate SET checked_at=now()-interval '2 days' WHERE id=?",c.id());
        assertThatThrownBy(()->service.approve(id,c.id(),"제공기관 정책명 대상 및 신청 절차를 직접 확인했습니다.","admin")).isInstanceOf(ResponseStatusException.class);
        service.recheck(id,c.id());assertThat(candidate().checkedAt()).isAfter(c.checkedAt());
        jdbc.update("UPDATE policy SET target_description='변경된 대상' WHERE id=?",id);
        assertThatThrownBy(()->service.approve(id,c.id(),"제공기관 정책명 대상 및 신청 절차를 직접 확인했습니다.","admin")).isInstanceOf(ResponseStatusException.class);
        assertThat(links.get(id).verifiedSourceUrl()).isNull();
    }
    @Test void invalidEvidenceRollsBackPublicationAndManualCheckAlsoBindsPolicyHash(){
        service.discover(id,"fixture-admin");var c=candidate();
        assertThatThrownBy(()->service.approve(id,c.id(),"짧음","admin")).isInstanceOf(IllegalArgumentException.class);
        assertThat(links.get(id).checkedAt()).isNull();assertThat(links.get(id).verifiedSourceUrl()).isNull();
        links.check(id,url);jdbc.update("UPDATE policy SET target_description='새 대상' WHERE id=?",id);
        assertThatThrownBy(()->links.approve(id,url,"제공기관 정책명 대상 및 신청 절차를 직접 확인했습니다.","admin")).isInstanceOf(ResponseStatusException.class);
    }
    @Test void rechecksPreserveOriginalBodyEvidenceAndEventsReturnTheMostRecentWindow(){
        var run=service.discover(id,"first-admin");var before=candidate();
        http.pages.put(url,"<h1>청년 월세 지원</h1><p>지원대상 청년 신청방법 온라인으로 변경</p>");
        var after=service.recheck(id,before.id(),"second-admin");assertThat(after.bodyHash()).isNotEqualTo(before.bodyHash());
        assertThat(jdbc.queryForList("SELECT evidence->>'bodyHash' FROM policy_link_discovery_event WHERE candidate_id=? AND evidence IS NOT NULL ORDER BY id",String.class,before.id())).containsExactly(before.bodyHash(),after.bodyHash());
        assertThat(jdbc.queryForObject("SELECT actor FROM policy_link_discovery_event WHERE candidate_id=? AND kind='RECHECK'",String.class,before.id())).isEqualTo("second-admin");
        for(int i=0;i<105;i++)jdbc.update("INSERT INTO policy_link_discovery_event(run_id,kind,url,status,reason) VALUES(?,'WINDOW','','TEST',?)",run.id(),"event-"+i);
        @SuppressWarnings("unchecked") var events=(List<Map<String,Object>>)service.events(id,run.id()).get("events");
        assertThat(events).hasSize(100);assertThat(events.getLast().get("reason")).isEqualTo("event-104");assertThat(events.getFirst().get("reason")).isEqualTo("event-5");
    }
    @Test void twoWorkersCannotExploreTheSamePolicyConcurrently()throws Exception {
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        var explorer=new OfficialLinkExplorer(http){@Override void pause(){} @Override public Result explore(Target target,List<String> seeds){entered.countDown();try{if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("timeout");}catch(InterruptedException e){throw new IllegalStateException(e);}return super.explore(target,seeds);}};
        service=new PolicyLinkDiscoveryService(jdbc,links,explorer,new ObjectMapper(),new DataSourceTransactionManager(jdbc.getDataSource()));
        var pool=Executors.newFixedThreadPool(2);
        try{var first=pool.submit(()->service.discover(id,"first"));assertThat(entered.await(10,TimeUnit.SECONDS)).isTrue();
            var second=pool.submit(()->service.discover(id,"second"));assertThatThrownBy(()->second.get(5,TimeUnit.SECONDS)).hasCauseInstanceOf(ResponseStatusException.class);
            release.countDown();var run=first.get(10,TimeUnit.SECONDS);assertThat(service.discover(id,"again").id()).isEqualTo(run.id());
            assertThat(jdbc.queryForObject("SELECT count(*) FROM policy_link_discovery_run WHERE policy_id=?",Integer.class,id)).isEqualTo(1);
        }finally{release.countDown();pool.shutdownNow();}
    }
}
