package io.aidlink.user;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.aidlink.user.application.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"aidlink.redis.enabled=false","aidlink.account.mail.enabled=true",
        "aidlink.account.mail.from=sender@aidlink.test",
        "aidlink.account.mail.allowed-recipients=email-change-it-old@example.test,email-change-it-new@example.test,email-change-it-other@example.test",
        "spring.mail.host=127.0.0.1","spring.mail.port=${AIDLINK_TEST_SMTP_PORT:11025}",
        "spring.mail.properties.mail.smtp.auth=false","spring.mail.properties.mail.smtp.starttls.enable=false",
        "spring.mail.properties.mail.smtp.starttls.required=false"})
@ActiveProfiles("postgres")
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named="AIDLINK_EMAIL_CHANGE_DB_TEST",matches="true")
class EmailChangePostgresTest {
    static final String OLD="email-change-it-old@example.test",NEW="email-change-it-new@example.test",
            OTHER="email-change-it-other@example.test",PASSWORD="email-change-it-password",IP="email-change-it-ip";
    @Autowired EmailChangeService change;
    @Autowired EmailChangeNoticeWorker notices;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserAccountOperations accounts;
    @Autowired PasswordResetService resets;
    @Autowired PasswordEncoder passwords;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @MockitoSpyBean AccountVerificationMailGateway mail;
    @MockitoSpyBean Clock clock;
    @MockitoBean(name="taskScheduler") TaskScheduler scheduler; // No background work against the shared local DB.
    @Value("${AIDLINK_TEST_MAILPIT_URL:http://127.0.0.1:18025}") String mailpitUrl;
    final AtomicReference<Instant> now=new AtomicReference<>();
    final Map<String,String> codes=new ConcurrentHashMap<>();
    long id,otherId;
    EmailChangeService.Caller caller;

    @BeforeEach void setup() {
        clean();
        now.set(Instant.parse("2026-12-01T12:00:00Z"));
        when(clock.instant()).thenAnswer(i->now.get());
        doAnswer(i->{codes.put(i.getArgument(0),i.getArgument(1));return i.callRealMethod();})
                .when(mail).sendEmailChangeCode(anyString(),anyString());
        accounts.register(OLD,PASSWORD);accounts.register(OTHER,PASSWORD);
        id=jdbc.queryForObject("SELECT id FROM app_user WHERE email=?",Long.class,OLD);
        otherId=jdbc.queryForObject("SELECT id FROM app_user WHERE email=?",Long.class,OTHER);
        caller=new EmailChangeService.Caller(id,0,"email-change-it-session-a");
    }
    @AfterEach void clean() {
        // This exact namespace is reserved for this suite. Existing app data and mailbox are retained.
        var ids=jdbc.queryForList("SELECT id FROM app_user WHERE email IN (?,?,?)",Long.class,OLD,NEW,OTHER);
        for(long userId:ids) {
            jdbc.update("DELETE FROM email_change_rate WHERE bucket IN (?,?,?,?)","reauth-user:"+userId,
                    "request-user:"+userId,"confirm-user:"+userId,"unused:"+userId);
            jdbc.update("DELETE FROM account_email_change_notice WHERE user_id=?",userId);
        }
        for(String ip:List.of(IP,"email-change-it-http")) for(String prefix:List.of("reauth-ip:","request-ip:","confirm-ip:"))
            jdbc.update("DELETE FROM email_change_rate WHERE bucket=?||encode(sha256(?::bytea),'hex')",prefix,ip);
        for(String email:List.of(OLD,NEW,OTHER)) {
            jdbc.update("DELETE FROM email_change_rate WHERE bucket='target:'||encode(sha256(?::bytea),'hex')",email);
            jdbc.update("DELETE FROM password_reset_request WHERE email=?",email);
            jdbc.update("DELETE FROM signup_email_challenge WHERE email=?",email);
        }
        jdbc.update("DELETE FROM password_reset_rate WHERE bucket='submit-ip:'||encode(sha256(?::bytea),'hex')",IP);
        jdbc.update("DELETE FROM app_user WHERE email IN (?,?,?)",OLD,NEW,OTHER);
    }
    void advance(long seconds){now.set(now.get().plusSeconds(seconds));}
    String proof(){return change.reauthenticate(caller,PASSWORD,IP).proof();}
    String send(String proof){change.request(caller,proof,NEW,IP);return codes.get(NEW);}
    String address(){return jdbc.queryForObject("SELECT email FROM app_user WHERE id=?",String.class,id);}
    void fails(HttpStatus status,Runnable action){assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode()).isEqualTo(status));}
    MockHttpServletRequestBuilder api(String path,MockHttpSession session,String json) {
        return post("/api/v1/me/email-change/"+path).session(session).with(csrf())
                .with(request->{request.setRemoteAddr("email-change-it-http");return request;})
                .contentType("application/json").content(json);
    }
    MockHttpSession login(String email)throws Exception {
        return (MockHttpSession)mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content(mapper.writeValueAsString(Map.of("email",email,"password",PASSWORD))))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }

    @Test void currentPasswordAndSessionBoundProofRequiredBeforeMail() {
        fails(HttpStatus.BAD_REQUEST,()->change.reauthenticate(caller,"wrong-password",IP));
        verify(mail,never()).sendEmailChangeCode(anyString(),anyString());
        String proof=proof();
        assertThat(proof).matches("[a-f0-9]{64}");
        assertThat(jdbc.queryForObject("SELECT proof_hash FROM email_change_challenge WHERE user_id=?",String.class,id)).isNotEqualTo(proof);
        fails(HttpStatus.BAD_REQUEST,()->change.request(new EmailChangeService.Caller(id,0,"other-session"),proof,NEW,IP));
        send(proof);
        assertThat(address()).isEqualTo(OLD);
    }
    @Test void confirmedEmailPreservesIdentityAndInvalidatesTwoSessionsTokensAndOldLogin()throws Exception {
        var a=login(OLD);var b=login(OLD);
        jdbc.update("INSERT INTO user_profile(user_id,region_code) VALUES(?,'SEOUL')",id);
        jdbc.update("INSERT INTO password_reset_token VALUES(?,?,?,?)",OLD,id,"a".repeat(64),Timestamp.from(now.get().plusSeconds(900)));
        jdbc.update("INSERT INTO password_reset_request VALUES(?,?)",OLD,Timestamp.from(now.get()));
        jdbc.update("INSERT INTO email_verification_token(user_id,token_hash,expires_at,created_at) VALUES(?,?,?,?)",id,"b".repeat(64),Timestamp.from(now.get().plusSeconds(900)),Timestamp.from(now.get()));
        String proof=mapper.readTree(mvc.perform(api("reauthenticate",a,mapper.writeValueAsString(Map.of("password",PASSWORD))))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andReturn().getResponse().getContentAsString()).path("proof").asText();
        mvc.perform(api("request",a,mapper.writeValueAsString(Map.of("proof",proof,"email",NEW))))
                .andExpect(status().isOk());
        assertThat(address()).isEqualTo(OLD);
        mvc.perform(api("confirm",a,mapper.writeValueAsString(Map.of("proof",proof,"code",codes.get(NEW)))))
                .andExpect(status().isNoContent());
        assertThat(address()).isEqualTo(NEW);
        assertThat(jdbc.queryForObject("SELECT region_code FROM user_profile WHERE user_id=?",String.class,id)).isEqualTo("SEOUL");
        mvc.perform(get("/api/v1/me/profile").session(a)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").session(b)).andExpect(jsonPath("$.authenticated").value(false));
        mvc.perform(get("/api/v1/auth/me")).andExpect(jsonPath("$.authenticated").value(false));
        mvc.perform(post("/api/v1/auth/login").contentType("application/json").content(mapper.writeValueAsString(Map.of("email",OLD,"password",PASSWORD))))
                .andExpect(status().isUnauthorized());
        login(NEW);
        for(String table:List.of("password_reset_token","email_verification_token","email_change_challenge"))
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM "+table+" WHERE user_id=?",Integer.class,id)).isZero();
        fails(HttpStatus.BAD_REQUEST,()->resets.reset("a".repeat(64),"another-password",IP));
        notices.processPendingForUser(id);
        assertThat(jdbc.queryForObject("SELECT status FROM account_email_change_notice WHERE user_id=?",String.class,id)).isEqualTo("SENT");
        verify(mail).sendEmailChangedNotice(eq(OLD),eq(NEW),any());
    }
    @Test void reauthAndCodeExpireAtExactBoundary() {
        String proof=proof();send(proof);advance(600);
        fails(HttpStatus.BAD_REQUEST,()->change.confirm(caller,proof,codes.get(NEW),IP));
        advance(300);fails(HttpStatus.BAD_REQUEST,()->change.request(caller,proof,NEW,IP));
        assertThat(address()).isEqualTo(OLD);
    }
    @Test void codeAcceptedImmediatelyBeforeExpiryAndCannotBeReused() {
        String proof=proof(),code=send(proof);advance(599);change.confirm(caller,proof,code,IP);
        fails(HttpStatus.BAD_REQUEST,()->change.confirm(caller,proof,code,IP));
    }
    @Test void resendAndReauthenticationInvalidateOldCodeAndProof() {
        String proof=proof(),old=send(proof);advance(60);String replacement=send(proof);
        if(old.equals(replacement)) {advance(60);replacement=send(proof);}
        fails(HttpStatus.BAD_REQUEST,()->change.confirm(caller,proof,old,IP));
        String newer=proof();fails(HttpStatus.BAD_REQUEST,()->change.request(caller,proof,NEW,IP));
        advance(60);String code=send(newer);change.confirm(caller,newer,code,IP);
    }
    @Test void fifthWrongCodePersistsAndLocksTheChallenge() {
        String proof=proof(),code=send(proof),wrong=code.equals("000000")?"999999":"000000";
        for(int i=0;i<5;i++) fails(HttpStatus.BAD_REQUEST,()->change.confirm(caller,proof,wrong,IP));
        fails(HttpStatus.BAD_REQUEST,()->change.confirm(caller,proof,code,IP));
        assertThat(jdbc.queryForObject("SELECT attempts FROM email_change_challenge WHERE user_id=?",Integer.class,id)).isEqualTo(5);
    }
    @Test void duplicateAndSameAddressAreRejectedAndConfirmedAgainAtCommit() {
        String proof=proof();
        fails(HttpStatus.BAD_REQUEST,()->change.request(caller,proof,OLD,IP));
        fails(HttpStatus.CONFLICT,()->change.request(caller,proof,OTHER.toUpperCase(Locale.ROOT),IP));
        String code=send(proof);accounts.register(NEW,PASSWORD);
        fails(HttpStatus.CONFLICT,()->change.confirm(caller,proof,code,IP));
        assertThat(address()).isEqualTo(OLD);
    }
    @Test void normalizedUniqueIndexReservesExistingAccountAddress() {
        assertThatThrownBy(()->jdbc.update("INSERT INTO app_user(email,password_hash,role,created_at,updated_at) VALUES(?,'unused','ROLE_USER',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",OLD.toUpperCase(Locale.ROOT)))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(address()).isEqualTo(OLD);
    }
    @Test void credentialChangeInvalidatesReauthenticationProof() {
        String proof=proof();
        jdbc.update("UPDATE app_user SET credential_version=credential_version+1 WHERE id=?",id);
        fails(HttpStatus.UNAUTHORIZED,()->change.request(caller,proof,NEW,IP));
        verify(mail,never()).sendEmailChangeCode(anyString(),anyString());
    }
    @Test void rateLimitsRemainAcrossWrongPasswordsAndResends() {
        for(int i=0;i<10;i++) fails(HttpStatus.BAD_REQUEST,()->change.reauthenticate(caller,"wrong",IP));
        fails(HttpStatus.TOO_MANY_REQUESTS,()->change.reauthenticate(caller,PASSWORD,IP));
        advance(3600);String proof=proof();send(proof);
        fails(HttpStatus.TOO_MANY_REQUESTS,()->send(proof));
        for(int i=0;i<4;i++){advance(60);send(proof);}
        advance(60);fails(HttpStatus.TOO_MANY_REQUESTS,()->send(proof));
    }
    @Test void smtpFailureDiscardsCodeKeepsLimitsAndDoesNotChangeAddress() {
        String proof=proof();
        doThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY,"uncertain")).when(mail).sendEmailChangeCode(anyString(),anyString());
        fails(HttpStatus.BAD_GATEWAY,()->send(proof));
        assertThat(jdbc.queryForObject("SELECT code_hash FROM email_change_challenge WHERE user_id=?",String.class,id)).isNull();
        assertThat(address()).isEqualTo(OLD);
        fails(HttpStatus.TOO_MANY_REQUESTS,()->send(proof));
    }
    @Test void notificationFailureDoesNotUndoChangeOrRetryUncertainDelivery() {
        String proof=proof(),code=send(proof);change.confirm(caller,proof,code,IP);
        doThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY,"uncertain")).when(mail).sendEmailChangedNotice(anyString(),anyString(),any());
        notices.processPendingForUser(id);notices.processPendingForUser(id);
        assertThat(address()).isEqualTo(NEW);
        assertThat(jdbc.queryForObject("SELECT status FROM account_email_change_notice WHERE user_id=?",String.class,id)).isEqualTo("UNKNOWN");
        verify(mail,times(1)).sendEmailChangedNotice(eq(OLD),eq(NEW),any());
    }
    @Test void concurrentConfirmationsHaveExactlyOneWinner()throws Exception {
        String proof=proof(),code=send(proof);
        race(()->change.confirm(caller,proof,code,IP),()->change.confirm(caller,proof,code,IP));
        assertThat(jdbc.queryForObject("SELECT credential_version FROM app_user WHERE id=?",Long.class,id)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account_email_change_notice WHERE user_id=?",Integer.class,id)).isEqualTo(1);
    }
    @Test void twoAccountsCannotConfirmTheSameAddress()throws Exception {
        String proof=proof(),first=send(proof);
        var other=new EmailChangeService.Caller(otherId,0,"email-change-it-session-b");
        String secondProof=change.reauthenticate(other,PASSWORD,IP).proof();advance(60);
        change.request(other,secondProof,NEW,IP);String second=codes.get(NEW);
        race(()->change.confirm(caller,proof,first,IP),()->change.confirm(other,secondProof,second,IP));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM app_user WHERE lower(email)=?",Integer.class,NEW)).isEqualTo(1);
    }
    private void race(Runnable a,Runnable b)throws Exception {
        var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            Callable<Boolean> x=()->{start.await();try{a.run();return true;}catch(ResponseStatusException e){return false;}};
            Callable<Boolean> y=()->{start.await();try{b.run();return true;}catch(ResponseStatusException e){return false;}};
            var first=pool.submit(x);var second=pool.submit(y);start.countDown();
            assertThat(List.of(first.get(20,TimeUnit.SECONDS),second.get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
        }
    }
    @Test void anonymousCsrfAndCrossPurposeProofAreRejected()throws Exception {
        mvc.perform(post("/api/v1/me/email-change/reauthenticate").with(csrf()).contentType("application/json").content("{\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized());
        var session=login(OLD);
        mvc.perform(post("/api/v1/me/email-change/reauthenticate").session(session).contentType("application/json").content("{\"password\":\"wrong\"}"))
                .andExpect(status().isForbidden());
        fails(HttpStatus.BAD_REQUEST,()->change.request(caller,"a".repeat(48),NEW,IP));
        assertThat(address()).isEqualTo(OLD);
    }
    @Test void actualSmtpHasPurposeSeparatedCodeAndOldAddressNotification() {
        String proof=proof(),code=send(proof);
        assertThat(code).matches("[0-9]{6}");
        String stored=jdbc.queryForObject("SELECT code_hash FROM email_change_challenge WHERE user_id=?",String.class,id);
        assertThat(passwords.matches(code,stored)).isTrue();assertThat(stored).isNotEqualTo(code);
        change.confirm(caller,proof,code,IP);notices.processPendingForUser(id);
        JsonNode list=RestClient.create(mailpitUrl).get().uri("/api/v1/messages?limit=100").retrieve().body(JsonNode.class);
        boolean codeFound=false,noticeFound=false;
        for(JsonNode summary:list.path("messages")) {
            if(!summary.path("To").toString().contains("email-change-it-")) continue;
            JsonNode message=RestClient.create(mailpitUrl).get().uri("/api/v1/message/"+summary.path("ID").asText()).retrieve().body(JsonNode.class);
            if(message.path("Subject").asText().contains("이메일 변경 인증") && message.path("Text").asText().contains(code)) codeFound=true;
            if(message.path("Subject").asText().contains("변경 안내") && message.path("Text").asText().contains(NEW)) noticeFound=true;
            assertThat(message.path("Text").asText()).doesNotContain(PASSWORD);
        }
        assertThat(codeFound).isTrue();assertThat(noticeFound).isTrue();
    }
    @Test void scheduledOldAddressMailIsCancelledAndInflightMailPreventsChange() {
        UUID report=UUID.randomUUID(),delivery=UUID.randomUUID();
        jdbc.update("INSERT INTO personal_briefing(id,user_id,status,created_at,profile_snapshot,report_payload) VALUES(?,?,'COMPLETED',?,'{}'::jsonb,'{}'::jsonb)",report,id,Timestamp.from(now.get()));
        jdbc.update("INSERT INTO personal_briefing_email_delivery(id,user_id,briefing_id,request_id,recipient_email,consented_at,scheduled_at,status,created_at) VALUES(?,?,?,?,?,?,?,'SENDING',?)",
                delivery,id,report,UUID.randomUUID(),OLD,Timestamp.from(now.get()),Timestamp.from(now.get()),Timestamp.from(now.get()));
        String proof=proof(),code=send(proof);
        fails(HttpStatus.CONFLICT,()->change.confirm(caller,proof,code,IP));assertThat(address()).isEqualTo(OLD);
        jdbc.update("UPDATE personal_briefing_email_delivery SET status='SCHEDULED' WHERE id=?",delivery);
        change.confirm(caller,proof,code,IP);
        assertThat(jdbc.queryForObject("SELECT status FROM personal_briefing_email_delivery WHERE id=?",String.class,delivery)).isEqualTo("CANCELLED");
    }
}
