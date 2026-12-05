package io.aidlink.briefing;

import io.aidlink.briefing.application.*;
import io.aidlink.user.application.*;
import io.aidlink.user.domain.UserProfile;
import io.aidlink.user.infrastructure.jpa.*;
import io.aidlink.eligibility.domain.EligibilityStatus;
import io.aidlink.policy.domain.PolicyAnalysisStatus;
import io.aidlink.policy.period.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** No application, HTTP server, or global due scan; every mutation belongs to this UUID fixture. */
@EnabledIfEnvironmentVariable(named="AIDLINK_TRIAL_DB_TEST",matches="true")
class FreeBriefingTrialPostgresTest {
    JdbcTemplate jdbc;DataSourceTransactionManager manager;PersonalBriefingService reports;WeeklyBriefingService weekly;
    BriefingGenerator generator;BriefingDeliveryService deliveries;BriefingMailGateway mail;
    AppUserJpaRepository users;UserProfileJpaRepository profiles;UserProfileOperations profileService;
    final Map<String,AppUserEntity> accounts=new HashMap<>();final List<Long> ids=new ArrayList<>();
    ObjectMapper mapper;UserProfile profile;long id;String email;Instant now=Instant.parse("2031-01-09T00:00:01Z");
    @BeforeAll static void migrate() {org.flywaydb.core.Flyway.configure().dataSource(System.getenv("AIDLINK_DB_URL"),System.getenv("AIDLINK_DB_USERNAME"),System.getenv("AIDLINK_DB_PASSWORD")).load().migrate();}
    @BeforeEach void setup() throws Exception {
        var ds=new DriverManagerDataSource(System.getenv("AIDLINK_DB_URL"),System.getenv("AIDLINK_DB_USERNAME"),System.getenv("AIDLINK_DB_PASSWORD"));
        jdbc=new JdbcTemplate(ds);manager=new DataSourceTransactionManager(ds);users=mock(AppUserJpaRepository.class);profiles=mock(UserProfileJpaRepository.class);profileService=mock(UserProfileOperations.class);
        generator=mock(BriefingGenerator.class);deliveries=mock(BriefingDeliveryService.class);mail=mock(BriefingMailGateway.class);mapper=new ObjectMapper().findAndRegisterModules();
        when(users.findByEmailIgnoreCase(anyString())).thenAnswer(i->Optional.ofNullable(accounts.get(i.getArgument(0))));
        when(profiles.existsById(anyLong())).thenReturn(true);profile=mapper.readValue("{\"regionCode\":\"SEOUL\"}",UserProfile.class);
        when(profileService.get(anyString())).thenReturn(profile);when(mail.available(anyString())).thenReturn(true);
        doReturn(content(false)).when(generator).generate(any(),any(),any());
        email=newAccount();id=accounts.get(email).getId();
        var candidates=mock(WeeklyBriefingCandidates.class);
        when(candidates.load(anyLong(),any(),any())).thenReturn(new WeeklyBriefingCandidates.Selection(List.of(),Map.of(),false));
        reports=new PersonalBriefingService(users,profiles,profileService,generator,jdbc,mapper,candidates);
        Clock clock=new Clock(){public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return now;}};
        weekly=new WeeklyBriefingService(jdbc,reports,deliveries,mail,clock,manager,true);
    }
    String newAccount() {
        String address="trial-unit-"+UUID.randomUUID()+"@example.test";
        long uid=jdbc.queryForObject("INSERT INTO app_user(email,password_hash,role,email_verified_at) VALUES(?,'{noop}disabled','ROLE_USER',CURRENT_TIMESTAMP) RETURNING id",Long.class,address);
        var user=new AppUserEntity(address,"{noop}disabled","ROLE_USER",Instant.now());ReflectionTestUtils.setField(user,"id",uid);user.markEmailVerified(Instant.now());accounts.put(address,user);ids.add(uid);return address;
    }
    @AfterEach void cleanup(){for(var uid:ids)jdbc.update("DELETE FROM app_user WHERE id=? AND email LIKE 'trial-unit-%@example.test'",uid);}
    BriefingContent content(boolean empty){
        var item=new BriefingContent.Item(1,"새 체험 보고서 정책","공식기관","주거",EligibilityStatus.UNKNOWN,PolicyAnalysisStatus.RAW,"추가 확인이 필요합니다.",List.of("대상 조건을 확인하세요."),null,null,new PublicApplicationPeriod(ApplicationWindow.Kind.YEAR_ROUND,"상시 접수",null,null,"API",null,null,false),null,null);
        return new BriefingContent(LocalDate.of(2031,1,9),"SEOUL",1,false,"최종 자격은 공식 안내를 확인하세요.",empty?List.of():List.of(item));
    }
    WeeklyBriefingService.Settings save(boolean enabled,boolean emailEnabled){return new TransactionTemplate(manager).execute(tx->weekly.save(email,enabled,4,LocalTime.of(9,0),emailEnabled));}
    void due(boolean mail){save(true,mail);jdbc.update("UPDATE briefing_schedule SET next_run_at=? WHERE user_id=?",Timestamp.from(now.minusSeconds(1)),id);}
    void runDue(){try{new TransactionTemplate(manager).executeWithoutResult(tx->ReflectionTestUtils.invokeMethod(weekly,"process",id,now));}catch(RuntimeException rollback){/* production boundary preserves due occurrence */}}
    int count(String table){return jdbc.queryForObject("SELECT count(*) FROM "+table+" WHERE user_id=?",Integer.class,id);}
    UUID latest(){return jdbc.queryForObject("SELECT id FROM personal_briefing WHERE user_id=? ORDER BY created_at DESC LIMIT 1",UUID.class,id);}
    @Test void freeScheduleIsAvailableButNeverAutomaticallyOptedIn(){
        assertThat(reports.access(email).subscribed()).isFalse();assertThat(reports.access(email).trialUsed()).isFalse();assertThat(reports.list(email)).isEmpty();
        assertThat(weekly.get(email).configured()).isFalse();assertThat(weekly.get(email).mode()).isEqualTo("TRIAL");assertThat(count("briefing_schedule")).isZero();
        assertThat(save(true,false).enabled()).isTrue();assertThat(jdbc.queryForObject("SELECT trial FROM briefing_schedule WHERE user_id=?",Boolean.class,id)).isTrue();
    }
    @Test void successConsumesOnceStopsAndKeepsTheSameReportAndPdfReadable(){
        due(false);runDue();runDue();assertThat(count("personal_briefing")).isEqualTo(1);assertThat(count("briefing_trial")).isEqualTo(1);
        assertThat(weekly.get(email).enabled()).isFalse();assertThat(weekly.get(email).nextRunAt()).isNull();
        assertThatThrownBy(()->save(true,false)).isInstanceOf(ResponseStatusException.class);
        var report=reports.get(email,latest());assertThat(reports.get(email,report.id())).isEqualTo(report);
        assertThat(new BriefingPdfRenderer().render(report)).startsWith((byte)'%',(byte)'P',(byte)'D',(byte)'F');assertThat(count("personal_briefing")).isEqualTo(1);
    }
    @Test void concurrentDueSubmissionsCommitOneSuccessfulTrial()throws Exception{
        due(false);var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        doAnswer(i->{entered.countDown();if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("timeout");return content(false);}).when(generator).generate(any(),any(),any());
        var pool=Executors.newFixedThreadPool(2);
        try{var first=pool.submit(this::runDue);assertThat(entered.await(10,TimeUnit.SECONDS)).isTrue();pool.submit(this::runDue).get(10,TimeUnit.SECONDS);release.countDown();first.get(10,TimeUnit.SECONDS);
            assertThat(count("briefing_trial")).isEqualTo(1);assertThat(count("personal_briefing")).isEqualTo(1);
        }finally{release.countDown();pool.shutdownNow();}
    }
    @Test void failedGenerationKeepsQuotaAndRequiresAnotherScheduledOccurrence(){
        due(false);doThrow(new IllegalStateException("synthetic generator failure")).when(generator).generate(any(),any(),any());runDue();
        assertThat(count("briefing_trial")).isZero();assertThat(reports.get(email,latest()).status()).isEqualTo("FAILED");assertThat(weekly.get(email).enabled()).isFalse();
        assertThat(save(true,false).nextRunAt()).isEqualTo(Instant.parse("2031-01-16T00:00:00Z"));
        now=now.plus(Duration.ofDays(7));doReturn(content(false)).when(generator).generate(any(),any(),any());runDue();
        assertThat(count("briefing_trial")).isEqualTo(1);assertThat(count("personal_briefing")).isEqualTo(2);
    }
    @Test void emptyCompletedReportDoesNotConsumeOrSend(){
        due(true);doReturn(content(true)).when(generator).generate(any(),any(),any());runDue();
        assertThat(reports.get(email,latest()).content().items()).isEmpty();assertThat(count("briefing_trial")).isZero();assertThat(weekly.get(email).enabled()).isFalse();verifyNoInteractions(deliveries);
    }
    @Test void ownershipAndFormerSubscriptionReportsRemainSeparated(){
        due(false);runDue();UUID trial=latest();String other=newAccount();
        assertThatThrownBy(()->reports.get(other,trial)).isInstanceOf(ResponseStatusException.class);
        new TransactionTemplate(manager).executeWithoutResult(tx->reports.setAccess(id,true,"trial-test"));
        var paid=new TransactionTemplate(manager).execute(tx->reports.create(email));assertThat(count("briefing_trial")).isEqualTo(1);
        new TransactionTemplate(manager).executeWithoutResult(tx->reports.setAccess(id,false,"trial-test"));
        assertThatThrownBy(()->reports.get(email,paid.id())).isInstanceOf(ResponseStatusException.class);assertThat(reports.get(email,trial).id()).isEqualTo(trial);
        assertThat(reports.list(email)).hasSize(1);assertThat(reports.access(email).trialUsed()).isTrue();
    }
    @Test void queueFailureRollsBackQuotaAndReportThenTheSameOccurrenceCanRetry(){
        due(true);doThrow(new IllegalStateException("synthetic queue failure")).when(deliveries).schedule(eq(email),any(),any(),isNull(),eq(true));runDue();
        assertThat(count("personal_briefing")).isZero();assertThat(count("briefing_trial")).isZero();assertThat(weekly.get(email).enabled()).isTrue();
        doAnswer(i->{UUID key=UUID.randomUUID(),report=i.getArgument(1);
            jdbc.update("INSERT INTO personal_briefing_email_delivery(id,user_id,briefing_id,request_id,recipient_email,consented_at,scheduled_at,status,created_at) VALUES(?,?,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'SCHEDULED',CURRENT_TIMESTAMP)",key,id,report,UUID.randomUUID(),email);
            return new BriefingDeliveryService.Delivery(key,report,"SCHEDULED",now,null,0,null);
        }).when(deliveries).schedule(eq(email),any(),any(),isNull(),eq(true));runDue();runDue();
        assertThat(count("briefing_trial")).isEqualTo(1);assertThat(count("personal_briefing_email_delivery")).isEqualTo(1);assertThat(weekly.get(email).enabled()).isFalse();
    }
    @Test void changingSubscriptionModeDoesNotReuseEmailConsent(){
        save(true,true);
        new TransactionTemplate(manager).executeWithoutResult(tx->reports.setAccess(id,true,"trial-test"));
        assertThat(weekly.get(email).mode()).isEqualTo("SUBSCRIPTION");assertThat(weekly.get(email).emailEnabled()).isFalse();
        save(true,true);
        new TransactionTemplate(manager).executeWithoutResult(tx->reports.setAccess(id,false,"trial-test"));
        assertThat(weekly.get(email).mode()).isEqualTo("TRIAL");assertThat(weekly.get(email).emailEnabled()).isFalse();
    }
    @Test void aPendingTrialStaysOneTrialIfSubscriptionIsGrantedBeforeItRuns(){
        due(false);new TransactionTemplate(manager).executeWithoutResult(tx->reports.setAccess(id,true,"trial-test"));runDue();
        assertThat(count("briefing_trial")).isEqualTo(1);assertThat(weekly.get(email).enabled()).isFalse();UUID report=latest();
        assertThat(jdbc.queryForObject("SELECT trial FROM personal_briefing WHERE id=?",Boolean.class,report)).isTrue();
        new TransactionTemplate(manager).executeWithoutResult(tx->reports.setAccess(id,false,"trial-test"));assertThat(reports.get(email,report).id()).isEqualTo(report);
    }

    @Test void unverifiedEmailCannotOptInButWebOnlyTrialStillWorks(){
        jdbc.update("UPDATE app_user SET email_verified_at=NULL WHERE id=?",id);assertThatThrownBy(()->save(true,true)).isInstanceOf(ResponseStatusException.class);
        due(false);runDue();assertThat(count("briefing_trial")).isEqualTo(1);verifyNoInteractions(deliveries);
    }
}
