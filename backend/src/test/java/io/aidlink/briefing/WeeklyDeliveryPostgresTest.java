package io.aidlink.briefing;

import io.aidlink.briefing.application.*;
import io.aidlink.user.infrastructure.jpa.*;
import io.aidlink.mail.MailRecipientPolicy;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.mail.*;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Exact per-account jobs on the existing database and Mailpit; never scans other jobs. */
@EnabledIfEnvironmentVariable(named="AIDLINK_WEEKLY_CONTENT_DB_TEST",matches="true")
class WeeklyDeliveryPostgresTest {
    JdbcTemplate jdbc;BriefingDeliveryService service;BriefingMailGateway mail;BriefingPdfRenderer pdf;
    PersonalBriefingService reports;AppUserJpaRepository users;long uid;String email;UUID report;
    @BeforeAll static void migrate() {org.flywaydb.core.Flyway.configure().dataSource(System.getenv("AIDLINK_DB_URL"),System.getenv("AIDLINK_DB_USERNAME"),System.getenv("AIDLINK_DB_PASSWORD")).load().migrate();}
    @BeforeEach void setup() {
        var ds=new DriverManagerDataSource(System.getenv("AIDLINK_DB_URL"),System.getenv("AIDLINK_DB_USERNAME"),System.getenv("AIDLINK_DB_PASSWORD"));
        jdbc=new JdbcTemplate(ds);email="weekly-delivery-"+UUID.randomUUID()+"@example.test";
        uid=jdbc.queryForObject("INSERT INTO app_user(email,role,password_hash,email_verified_at) VALUES(?,'ROLE_USER','disabled',CURRENT_TIMESTAMP) RETURNING id",Long.class,email);
        report=UUID.randomUUID();jdbc.update("INSERT INTO personal_briefing(id,user_id,status,created_at,profile_snapshot,report_payload) VALUES(?,?,'COMPLETED',CURRENT_TIMESTAMP,'{}','{}')",report,uid);
        var user=new AppUserEntity(email,"disabled","ROLE_USER",Instant.now());ReflectionTestUtils.setField(user,"id",uid);user.markEmailVerified(Instant.now());
        users=mock(AppUserJpaRepository.class);when(users.findById(uid)).thenReturn(Optional.of(user));when(users.findByEmailIgnoreCase(email)).thenReturn(Optional.of(user));
        reports=mock(PersonalBriefingService.class);mail=mock(BriefingMailGateway.class);pdf=mock(BriefingPdfRenderer.class);
        var content=new BriefingContent(LocalDate.now(),"SEOUL",1,false,"검증용 보고서",List.of());
        when(reports.get(email,report)).thenReturn(new PersonalBriefingService.Report(report,"COMPLETED",Instant.now(),content,null));
        when(pdf.render(any())).thenReturn("%PDF-qa".getBytes());
        service=new BriefingDeliveryService(jdbc,users,reports,pdf,mail,new DataSourceTransactionManager(ds));
    }
    UUID job() {
        UUID id=UUID.randomUUID();jdbc.update("INSERT INTO personal_briefing_email_delivery(id,user_id,briefing_id,request_id,recipient_email,consented_at,scheduled_at,status,created_at) VALUES(?,?,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'SCHEDULED',CURRENT_TIMESTAMP)",id,uid,report,UUID.randomUUID(),email);return id;
    }
    void dispatch(UUID id){ReflectionTestUtils.invokeMethod(service,"dispatch",id);}
    Map<String,Object> state(UUID id){return jdbc.queryForMap("SELECT status,attempt_count,sent_at,smtp_message_id,failure_message FROM personal_briefing_email_delivery WHERE id=?",id);}
    @AfterEach void clean(){if(uid!=0)jdbc.update("DELETE FROM app_user WHERE id=? AND email=?",uid,email);}
    @Test void authenticationFailureAndPdfFailureAreTerminalWithoutResending() {
        var auth=job();doThrow(new MailAuthenticationException("secret")).when(mail).report(any(),any(),any(),any());dispatch(auth);dispatch(auth);
        assertThat(state(auth)).containsEntry("status","FAILED").containsEntry("attempt_count",1).containsEntry("sent_at",null);
        verify(mail,times(1)).report(any(),any(),any(),any());
        var prep=job();doThrow(new IllegalStateException("private details")).when(pdf).render(any());dispatch(prep);dispatch(prep);
        assertThat(state(prep)).containsEntry("status","FAILED");verify(mail,times(1)).report(any(),any(),any(),any());
        assertThat(state(auth).get("failure_message").toString()).doesNotContain("secret");
    }
    @Test void smtpAndUnexpectedTransportFailuresStayUnknownAfterRepeatedPolling() {
        for(RuntimeException error:List.of(new MailSendException("private"),new IllegalStateException("after acceptance"))) {
            var id=job();doThrow(error).when(mail).report(any(),any(),any(),any());dispatch(id);dispatch(id);
            assertThat(state(id)).containsEntry("status","UNKNOWN").containsEntry("attempt_count",1).containsEntry("sent_at",null);
            verify(mail,times(1)).report(any(),any(),any(),eq(id));
        }
    }
    @Test void crashRecoveryNeverResendsOrChangesAnAlreadyAcceptedHistory() {
        var id=job();jdbc.update("UPDATE personal_briefing_email_delivery SET status='SENDING',attempt_count=1,started_at=CURRENT_TIMESTAMP-INTERVAL '11 minutes' WHERE id=?",id);
        ReflectionTestUtils.invokeMethod(service,"recoverStale",id);dispatch(id);
        assertThat(state(id)).containsEntry("status","UNKNOWN");verifyNoInteractions(mail);
        var sent=job();when(mail.report(any(),any(),any(),eq(sent))).thenReturn("<receipt@aidlink.test>");dispatch(sent);
        ReflectionTestUtils.invokeMethod(service,"recoverStale",sent);dispatch(sent);
        assertThat(state(sent)).containsEntry("status","SENT").containsEntry("smtp_message_id","<receipt@aidlink.test>");
        assertThat(state(sent).get("sent_at")).isNotNull();verify(mail,times(1)).report(any(),any(),any(),eq(sent));
    }
    @Test void concurrentWorkersOnlyAttemptOneSend() throws Exception {
        var id=job();var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        when(mail.report(any(),any(),any(),eq(id))).thenAnswer(i->{entered.countDown();if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("timeout");return "<once@test>";});
        var pool=Executors.newFixedThreadPool(2);
        try {var first=pool.submit(()->dispatch(id));assertThat(entered.await(10,TimeUnit.SECONDS)).isTrue();pool.submit(()->dispatch(id)).get(10,TimeUnit.SECONDS);release.countDown();first.get(10,TimeUnit.SECONDS);dispatch(id);
            assertThat(state(id)).containsEntry("status","SENT").containsEntry("attempt_count",1);verify(mail,times(1)).report(any(),any(),any(),eq(id));
        } finally {release.countDown();pool.shutdownNow();}
    }
    @Test void actualMailpitAcceptanceRecordsTheRfcMessageIdAndAttachment() throws Exception {
        var sender=new JavaMailSenderImpl();sender.setHost(System.getenv().getOrDefault("AIDLINK_TEST_SMTP_HOST","127.0.0.1"));sender.setPort(Integer.parseInt(System.getenv().getOrDefault("AIDLINK_TEST_SMTP_PORT","11025")));
        var policy=new MailRecipientPolicy(false,"aidlink.test");
        var gateway=new BriefingMailGateway(sender,true,"noreply@aidlink.test",email,policy);
        var ds=jdbc.getDataSource();service=new BriefingDeliveryService(jdbc,users,reports,pdf,gateway,new DataSourceTransactionManager(ds));
        var id=job();dispatch(id);dispatch(id);
        assertThat(state(id)).containsEntry("status","SENT").containsEntry("attempt_count",1);
        String messageId=(String)state(id).get("smtp_message_id");assertThat(messageId).isNotBlank();
        var client=org.springframework.web.client.RestClient.create(System.getenv().getOrDefault("AIDLINK_TEST_MAILPIT_URL","http://127.0.0.1:18025"));
        var found=client.get().uri("/api/v1/search?query="+email).retrieve().body(com.fasterxml.jackson.databind.JsonNode.class);
        assertThat(found.path("messages").size()).isEqualTo(1);
        String mailId=found.path("messages").get(0).path("ID").asText();
        String raw=client.get().uri("/api/v1/message/"+mailId+"/raw").retrieve().body(String.class);
        assertThat(raw).contains(messageId,"application/pdf");
        var message = new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),
                new java.io.ByteArrayInputStream(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var parts = (jakarta.mail.Multipart) message.getContent();
        assertThat(parts.getBodyPart(parts.getCount() - 1).getFileName()).isEqualTo(reports.get(email, report).pdfFilename());
    }
}
