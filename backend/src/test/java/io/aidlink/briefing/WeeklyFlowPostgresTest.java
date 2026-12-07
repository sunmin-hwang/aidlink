package io.aidlink.briefing;

import io.aidlink.briefing.application.*;
import io.aidlink.eligibility.application.*;
import io.aidlink.eligibility.domain.*;
import io.aidlink.mail.MailRecipientPolicy;
import io.aidlink.observability.AidLinkMetrics;
import io.aidlink.policy.application.*;
import io.aidlink.policy.domain.*;
import io.aidlink.user.application.*;
import io.aidlink.user.infrastructure.jpa.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.mail.*;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Collection history -> saved profile/bookmark -> weekly snapshot -> PDF/SMTP -> same run. */
@EnabledIfEnvironmentVariable(named="AIDLINK_WEEKLY_CONTENT_DB_TEST",matches="true")
class WeeklyFlowPostgresTest {
    JdbcTemplate jdbc;long uid,pid;String email,external;
    @BeforeAll static void migrate() {org.flywaydb.core.Flyway.configure().dataSource(System.getenv("AIDLINK_DB_URL"),System.getenv("AIDLINK_DB_USERNAME"),System.getenv("AIDLINK_DB_PASSWORD")).load().migrate();}
    @BeforeEach void setup() {
        jdbc=new JdbcTemplate(new DriverManagerDataSource(System.getenv("AIDLINK_DB_URL"),System.getenv("AIDLINK_DB_USERNAME"),System.getenv("AIDLINK_DB_PASSWORD")));
        external="weekly-flow-"+UUID.randomUUID();email=external+"@example.test";
        uid=jdbc.queryForObject("INSERT INTO app_user(email,role,password_hash,email_verified_at) VALUES(?,'ROLE_USER','disabled',CURRENT_TIMESTAMP) RETURNING id",Long.class,email);
        jdbc.update("INSERT INTO briefing_test_access VALUES(?,true,'weekly-flow',CURRENT_TIMESTAMP)",uid);
        jdbc.update("INSERT INTO user_profile(user_id,region_code) VALUES(?,'SEOUL')",uid);
        pid=jdbc.queryForObject("INSERT INTO policy(external_id,name,provider,category,region_code,description,target_description,support_content,application_method,application_url,source_url,analysis_status) VALUES(?,'주간 변경 검증용 정책','기관','교육','SEOUL','설명','학생','지원','상시','','','RAW') RETURNING id",Long.class,external);
        jdbc.update("INSERT INTO policy_source(policy_id,source,external_id,source_url) VALUES(?,'WEEKLY_TEST',?,'')",pid,external);
        jdbc.update("INSERT INTO policy_bookmark(user_id,policy_id) VALUES(?,?)",uid,pid);
    }
    @AfterEach void clean() {
        if(external!=null)jdbc.update("DELETE FROM raw_policy WHERE source='WEEKLY_TEST' AND external_id=?",external);
        if(pid!=0)jdbc.update("DELETE FROM policy WHERE id=? AND external_id=?",pid,external);
        if(uid!=0)jdbc.update("DELETE FROM app_user WHERE id=? AND email=?",uid,email);
    }
    @ParameterizedTest @ValueSource(strings={"SUCCESS","AUTH","UNKNOWN","NO_CONSENT"})
    void weeklyChangeAndDeliveryOutcomeRemainLinkedWithoutResendOrRegeneration(String outcome) throws Exception {
        Instant now=Instant.now();
        for(int revision:List.of(1,2))jdbc.update("INSERT INTO raw_policy(source,external_id,raw_payload,content_hash,collected_at) VALUES('WEEKLY_TEST',?,CAST(? AS jsonb),?,?)",external,
            revision==1?"{\"target\":\"청년\"}":"{\"target\":\"학생\"}",String.format("%064d",revision),Timestamp.from(now.minus(Duration.ofDays(revision==1?20:1))));
        var policy=new Policy(pid,external,"주간 변경 검증용 정책","기관","교육","SEOUL","설명","학생","지원",null,null,"상시","","","",null,PolicyAnalysisStatus.RAW,null);
        var catalog=mock(PolicyCatalog.class);when(catalog.findById(pid)).thenReturn(Optional.of(policy));
        var eligibilityCatalog=mock(EligibilityPolicyCatalog.class);when(eligibilityCatalog.findWithRules(any(),any())).thenReturn(List.of());
        when(eligibilityCatalog.findPage(any(),any(),anyList(),any(),anyInt(),anyInt(),any())).thenReturn(new PageResult<>(List.of(),0,0,100));
        var engine=new EligibilityService(new RuleEngine(new ConditionValueResolver()),new NearMissClassifier(),mock(AidLinkMetrics.class));
        var user=new AppUserEntity(email,"disabled","ROLE_USER",now);ReflectionTestUtils.setField(user,"id",uid);user.markEmailVerified(now);
        var users=mock(AppUserJpaRepository.class);when(users.findByEmailIgnoreCase(email)).thenReturn(Optional.of(user));when(users.findById(uid)).thenReturn(Optional.of(user));
        var profiles=mock(UserProfileJpaRepository.class);when(profiles.existsById(uid)).thenReturn(true);
        var mapper=new ObjectMapper().findAndRegisterModules();
        var profileService=mock(UserProfileOperations.class);when(profileService.get(email)).thenReturn(mapper.readValue("{\"regionCode\":\"SEOUL\"}",io.aidlink.user.domain.UserProfile.class));
        var reports=new PersonalBriefingService(users,profiles,profileService,new BriefingGenerator(eligibilityCatalog,engine),jdbc,mapper,new WeeklyBriefingCandidates(jdbc,catalog));
        var sender=new JavaMailSenderImpl();sender.setHost(System.getenv().getOrDefault("AIDLINK_TEST_SMTP_HOST","127.0.0.1"));sender.setPort(Integer.parseInt(System.getenv().getOrDefault("AIDLINK_TEST_SMTP_PORT","11025")));
        var mail=spy(new BriefingMailGateway(sender,true,"noreply@aidlink.test",email,new MailRecipientPolicy(false,"aidlink.test")));
        if(outcome.equals("AUTH"))doThrow(new MailAuthenticationException("private")).when(mail).report(any(),any(),any(),any());
        if(outcome.equals("UNKNOWN"))doThrow(new MailSendException("ambiguous")).when(mail).report(any(),any(),any(),any());
        var manager=new DataSourceTransactionManager(jdbc.getDataSource());var tx=new TransactionTemplate(manager);
        var pdf=new BriefingPdfRenderer();var delivery=new BriefingDeliveryService(jdbc,users,reports,pdf,mail,manager);
        var weekly=new WeeklyBriefingService(jdbc,reports,delivery,mail,Clock.fixed(now,ZoneOffset.UTC),manager,true);
        var slot=now.minusSeconds(60).atZone(WeeklyBriefingTime.ZONE).withSecond(0).withNano(0);
        tx.executeWithoutResult(s->weekly.save(email,true,slot.getDayOfWeek().getValue(),LocalTime.of(9,0),!outcome.equals("NO_CONSENT")));
        jdbc.update("UPDATE briefing_schedule SET local_time=?,next_run_at=? WHERE user_id=?",java.sql.Time.valueOf(slot.toLocalTime()),Timestamp.from(slot.toInstant()),uid);
        tx.executeWithoutResult(s->ReflectionTestUtils.invokeMethod(weekly,"process",uid,now));
        var run=weekly.get(email).lastRun();assertThat(run.status()).isEqualTo("CREATED");
        var report=reports.get(email,run.reportId());assertThat(report.content().items().getFirst().reason()).contains("저장한 정책","조건 변경 감지");
        var item = report.content().items().getFirst();
        assertThat(item.status()).isEqualTo(EligibilityStatus.UNKNOWN);
        assertThat(item.applicationDetails().changes()).singleElement().asString()
                .contains("수집 원문의 지원 대상", "이전: 청년", "변경 후: 학생");
        try(var doc=org.apache.pdfbox.Loader.loadPDF(pdf.render(report))) {
            assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(doc))
                    .contains("저장한 정책", "최근 7일에 확인한 변경", "이전: 청년", "변경 후: 학생");
        }
        var jobs=jdbc.queryForList("SELECT id FROM personal_briefing_email_delivery WHERE user_id=?",UUID.class,uid);
        if(outcome.equals("NO_CONSENT")){assertThat(jobs).isEmpty();verify(mail,never()).report(any(),any(),any(),any());}
        else {
            assertThat(jobs).hasSize(1);var id=jobs.getFirst();ReflectionTestUtils.invokeMethod(delivery,"dispatch",id);ReflectionTestUtils.invokeMethod(delivery,"dispatch",id);
            assertThat(weekly.get(email).lastRun().deliveryStatus()).isEqualTo(switch(outcome){case "SUCCESS"->"SENT";case "AUTH"->"FAILED";default->"UNKNOWN";});
            verify(mail,times(1)).report(any(),any(),any(),eq(id));
        }
        tx.executeWithoutResult(s->ReflectionTestUtils.invokeMethod(weekly,"process",uid,now));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM personal_briefing WHERE user_id=?",Integer.class,uid)).isEqualTo(1);
        assertThat(reports.get(email,run.reportId())).isEqualTo(report);
    }
}
