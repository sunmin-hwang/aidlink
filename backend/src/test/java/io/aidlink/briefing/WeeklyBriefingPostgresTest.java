package io.aidlink.briefing;

import io.aidlink.briefing.application.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Uses only its own UUID account on the supplied existing database. No app/scheduler starts. */
@EnabledIfEnvironmentVariable(named="AIDLINK_WEEKLY_DB_TEST", matches="true")
class WeeklyBriefingPostgresTest {
    @BeforeAll static void migrateSchema() {
        // A fresh CI database must not depend on another test class running first.
        org.flywaydb.core.Flyway.configure().dataSource(System.getenv("AIDLINK_DB_URL"),
            System.getenv("AIDLINK_DB_USERNAME"),System.getenv("AIDLINK_DB_PASSWORD")).load().migrate();
    }
    JdbcTemplate jdbc; DataSourceTransactionManager manager; WeeklyBriefingService service;
    PersonalBriefingService reports; BriefingDeliveryService deliveries; BriefingMailGateway mail;
    String email; long id;
    final Instant now=Instant.parse("2031-01-09T00:00:01Z");
    @BeforeEach void setup() {
        var ds=new DriverManagerDataSource(System.getenv("AIDLINK_DB_URL"),System.getenv("AIDLINK_DB_USERNAME"),System.getenv("AIDLINK_DB_PASSWORD"));
        jdbc=new JdbcTemplate(ds); manager=new DataSourceTransactionManager(ds);
        email="weekly-unit-"+UUID.randomUUID()+"@example.test";
        id=jdbc.queryForObject("INSERT INTO app_user(email,role,password_hash,email_verified_at) VALUES(?,'ROLE_USER','{noop}disabled',CURRENT_TIMESTAMP) RETURNING id",Long.class,email);
        jdbc.update("INSERT INTO briefing_test_access VALUES(?,true,'weekly-test',CURRENT_TIMESTAMP)",id);
        reports=mock(PersonalBriefingService.class); deliveries=mock(BriefingDeliveryService.class); mail=mock(BriefingMailGateway.class);
        when(mail.available(email)).thenReturn(true);
        service=new WeeklyBriefingService(jdbc,reports,deliveries,mail,Clock.fixed(now,ZoneOffset.UTC),manager,true);
        doAnswer(invocation->report()).when(reports).createForSchedule(email,false);
    }
    @AfterEach void cleanup() { if(jdbc!=null && id!=0) jdbc.update("DELETE FROM app_user WHERE id=? AND email=?",id,email); }
    PersonalBriefingService.Report report() {
        var key=UUID.randomUUID();
        jdbc.update("INSERT INTO personal_briefing(id,user_id,status,created_at,profile_snapshot,report_payload) VALUES(?,?,'COMPLETED',CURRENT_TIMESTAMP,'{}','{}')",key,id);
        return new PersonalBriefingService.Report(key,"COMPLETED",now,null,null);
    }
    WeeklyBriefingService.Settings save(boolean enabled, int day, boolean emailEnabled) {
        return new TransactionTemplate(manager).execute(tx->service.save(email,enabled,day,LocalTime.of(9,0),emailEnabled));
    }
    void due() { save(true,4,false); jdbc.update("UPDATE briefing_schedule SET next_run_at=? WHERE user_id=?",Timestamp.from(now.minusSeconds(1)),id); }
    void runDue() {
        // Exercise the same transactional worker on this fixture only. Never scan
        // or change another account's due schedule on an existing development DB.
        try {
            new TransactionTemplate(manager).executeWithoutResult(tx->
                org.springframework.test.util.ReflectionTestUtils.invokeMethod(service,"process",id,now));
        } catch(RuntimeException expectedRollback) { /* Same rollback/retry boundary as processDue. */ }
    }
    int count(String table) { return jdbc.queryForObject("SELECT count(*) FROM "+table+" WHERE user_id=?",Integer.class,id); }
    @Test void oneWeekdayIdempotentSavePauseAndResume() {
        assertThat(service.get(email).configured()).isFalse();
        var first=save(true,4,false);
        assertThat(first.nextRunAt()).isEqualTo(Instant.parse("2031-01-16T00:00:00Z"));
        assertThat(save(true,4,false).nextRunAt()).isEqualTo(first.nextRunAt());
        assertThat(save(false,4,false).nextRunAt()).isNull();
        assertThat(save(true,4,false).enabled()).isTrue();
        assertThat(count("briefing_schedule")).isEqualTo(1);
        assertThatThrownBy(()->save(true,8,false)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.save(email,true,4,LocalTime.of(9,0,1),false)).isInstanceOf(ResponseStatusException.class);
    }
    @Test void halfHourTimesAreRequiredWithoutRewritingExistingSchedules() {
        var tx=new TransactionTemplate(manager);
        for(var invalid:List.of(LocalTime.of(9,15),LocalTime.of(23,59),LocalTime.of(9,30,1)))
            assertThatThrownBy(()->tx.execute(s->service.save(email,true,4,invalid,false)))
                .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(400));
        assertThat(count("briefing_schedule")).isZero();
        assertThat(tx.execute(s->service.save(email,true,4,LocalTime.of(23,30),false)).time()).isEqualTo("23:30");
        jdbc.update("UPDATE briefing_schedule SET local_time='09:15' WHERE user_id=?",id);
        assertThat(service.get(email).time()).isEqualTo("09:15");
        assertThat(tx.execute(s->service.save(email,false,4,LocalTime.of(9,15),false)).enabled()).isFalse();
        assertThatThrownBy(()->tx.execute(s->service.save(email,true,4,LocalTime.of(9,15),false)))
            .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(400));
        assertThat(tx.execute(s->service.save(email,true,4,LocalTime.of(9,30),false)).time()).isEqualTo("09:30");
    }
    @Test void concurrentWorkersCommitOnlyOneReportAndAdvanceSevenDays() throws Exception {
        due(); var entered=new CountDownLatch(1); var release=new CountDownLatch(1);
        doAnswer(i->{ entered.countDown(); if(!release.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("timeout"); return report(); }).when(reports).createForSchedule(email,false);
        var pool=Executors.newFixedThreadPool(2);
        try {
            var first=pool.submit(()->runDue()); assertThat(entered.await(10,TimeUnit.SECONDS)).isTrue();
            var second=pool.submit(()->runDue()); second.get(10,TimeUnit.SECONDS); release.countDown(); first.get(10,TimeUnit.SECONDS);
            runDue();
            assertThat(count("personal_briefing")).isEqualTo(1); assertThat(count("briefing_schedule_run")).isEqualTo(1);
            assertThat(service.get(email).nextRunAt()).isEqualTo(Instant.parse("2031-01-16T00:00:00Z"));
        } finally { release.countDown(); pool.shutdownNow(); }
    }
    @Test void changingWeekdayAfterACompletedRunCannotGenerateTwiceInOneWeek() {
        due(); runDue();
        assertThat(save(true,5,false).nextRunAt()).isEqualTo(Instant.parse("2031-01-17T00:00:00Z"));
        runDue(); assertThat(count("personal_briefing")).isEqualTo(1);
    }
    @Test void rollbackRemovesPartialReportThenRetryCommitsOnce() {
        due(); doAnswer(i->{report();throw new IllegalStateException("synthetic failure");}).when(reports).createForSchedule(email,false);
        runDue(); assertThat(count("personal_briefing")).isZero(); assertThat(count("briefing_schedule_run")).isZero();
        doAnswer(i->report()).when(reports).createForSchedule(email,false); runDue();runDue();
        assertThat(count("personal_briefing")).isEqualTo(1);
    }
    @Test void missingProfileSkipsAndRevocationStops() {
        due(); doThrow(new ResponseStatusException(HttpStatus.CONFLICT)).when(reports).createForSchedule(email,false);runDue();
        assertThat(service.get(email).lastRun().status()).isEqualTo("SKIPPED_PROFILE");
        assertThat(service.get(email).nextRunAt()).isAfter(now);
        jdbc.update("UPDATE briefing_schedule SET next_run_at=? WHERE user_id=?",Timestamp.from(now.minusSeconds(1)),id);
        jdbc.update("UPDATE briefing_test_access SET enabled=false WHERE user_id=?",id);runDue();
        assertThat(jdbc.queryForObject("SELECT enabled FROM briefing_schedule WHERE user_id=?",Boolean.class,id)).isFalse();
    }
    @Test void restartCatchesOnlyLatestWeekAndChangedEmailDoesNotSend() {
        save(true,4,true);jdbc.update("UPDATE briefing_schedule SET next_run_at=?,consent_email='old@example.test' WHERE user_id=?",Timestamp.from(now.minus(Duration.ofDays(60))),id);
        runDue(); runDue();
        assertThat(count("personal_briefing")).isEqualTo(1); assertThat(service.get(email).lastRun().scheduledFor()).isEqualTo(now.minusSeconds(1));
        verifyNoInteractions(deliveries);
    }
    @Test void pausingCancelsOnlyRecurringQueuedMailEvenWhenMailUnavailable() {
        save(true,4,true);jdbc.update("UPDATE briefing_schedule SET next_run_at=? WHERE user_id=?",Timestamp.from(now.minusSeconds(1)),id);
        when(deliveries.schedule(eq(email),any(),any(),isNull(),eq(true))).thenAnswer(i->{
            UUID key=UUID.randomUUID(), report=i.getArgument(1);
            jdbc.update("INSERT INTO personal_briefing_email_delivery(id,user_id,briefing_id,request_id,recipient_email,consented_at,scheduled_at,status,created_at) VALUES(?,?,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'SCHEDULED',CURRENT_TIMESTAMP)",key,id,report,UUID.randomUUID(),email);
            return new BriefingDeliveryService.Delivery(key,report,"SCHEDULED",now,null,0,null);
        });
        runDue();assertThat(count("personal_briefing_email_delivery")).isEqualTo(1);
        when(mail.available(email)).thenReturn(false);save(false,4,true);
        assertThat(jdbc.queryForObject("SELECT status FROM personal_briefing_email_delivery WHERE user_id=?",String.class,id)).isEqualTo("CANCELLED");
    }
}
