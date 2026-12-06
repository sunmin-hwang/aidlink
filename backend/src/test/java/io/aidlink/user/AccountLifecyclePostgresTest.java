package io.aidlink.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.aidlink.user.application.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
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
        "aidlink.account.mail.allowed-recipients=lifecycle-it-user@example.test,lifecycle-it-other@example.test",
        "spring.mail.host=127.0.0.1","spring.mail.port=${AIDLINK_TEST_SMTP_PORT:11025}",
        "spring.mail.properties.mail.smtp.auth=false","spring.mail.properties.mail.smtp.starttls.enable=false",
        "spring.mail.properties.mail.smtp.starttls.required=false"})
@ActiveProfiles("postgres") @AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named="AIDLINK_LIFECYCLE_DB_TEST",matches="true")
class AccountLifecyclePostgresTest {
    static final String EMAIL="lifecycle-it-user@example.test",OTHER="lifecycle-it-other@example.test",
            PASSWORD="lifecycle-it-password",IP="lifecycle-it-ip",SESSION="lifecycle-it-session";
    @Autowired AccountLifecycleService lifecycle;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserAccountOperations accounts;
    @Autowired SignupVerificationService signup;
    @Autowired PasswordResetService resets;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @MockitoSpyBean Clock clock;
    @MockitoSpyBean AccountErasureLedger ledger;
    @MockitoSpyBean AccountVerificationMailGateway mail;
    @MockitoBean(name="taskScheduler") TaskScheduler scheduler;
    private final String loginSource = "lifecycle-login-" + UUID.randomUUID();
    final AtomicReference<Instant> now=new AtomicReference<>();
    final AtomicReference<String> code=new AtomicReference<>(),resetLink=new AtomicReference<>();
    long id,otherId;
    @BeforeEach void setup() {
        clean();now.set(Instant.parse("2026-12-01T12:00:00Z"));when(clock.instant()).thenAnswer(i->now.get());
        doAnswer(i->{code.set(i.getArgument(1));return i.callRealMethod();}).when(mail).send(anyString(),anyString());
        doAnswer(i->{resetLink.set(i.getArgument(1));return i.callRealMethod();}).when(mail).sendPasswordReset(anyString(),anyString());
        accounts.register(EMAIL,PASSWORD);accounts.register(OTHER,PASSWORD);
        id=jdbc.queryForObject("SELECT id FROM app_user WHERE email=?",Long.class,EMAIL);
        otherId=jdbc.queryForObject("SELECT id FROM app_user WHERE email=?",Long.class,OTHER);
    }
    @AfterEach void clean() {
        for(long userId:jdbc.queryForList("SELECT id FROM app_user WHERE email IN (?,?)",Long.class,EMAIL,OTHER)) {
            jdbc.update("DELETE FROM simulation WHERE user_id=?",userId);
            jdbc.update("DELETE FROM account_email_change_notice WHERE user_id=?",userId);
            jdbc.update("DELETE FROM account_lifecycle_rate WHERE bucket=?","withdraw-user:"+userId);
        }
        jdbc.update("DELETE FROM admin_review WHERE reason='LIFECYCLE_IT'");
        for(String email:List.of(EMAIL,OTHER)) {
            jdbc.update("DELETE FROM signup_email_challenge WHERE email=?",email);
            jdbc.update("DELETE FROM password_reset_request WHERE email=?",email);
            for(String table:List.of("account_lifecycle_rate","signup_email_rate","password_reset_rate"))
                jdbc.update("DELETE FROM "+table+" WHERE bucket IN ('email:'||encode(sha256(?::bytea),'hex'),'recover-email:'||encode(sha256(?::bytea),'hex'))",email,email);
        }
        for(String table:List.of("account_lifecycle_rate","signup_email_rate","password_reset_rate"))
            for(String prefix:List.of("withdraw-ip:","recover-ip:","restore-ip:","ip:","request-ip:","submit-ip:"))
                for(String ip:List.of(IP,"lifecycle-it-http")) jdbc.update("DELETE FROM "+table+" WHERE bucket=?||encode(sha256(?::bytea),'hex')",prefix,ip);
        jdbc.update("DELETE FROM app_user WHERE email IN (?,?)",EMAIL,OTHER);
    }
    void advance(long seconds){now.set(now.get().plusSeconds(seconds));}
    Instant withdraw(){return lifecycle.withdraw(id,version(),PASSWORD,true,IP);}
    long version(){return jdbc.queryForObject("SELECT credential_version FROM app_user WHERE id=?",Long.class,id);}
    String state(){return jdbc.queryForObject("SELECT account_status FROM app_user WHERE id=?",String.class,id);}
    String proof(){return lifecycle.authenticateRecovery(EMAIL,PASSWORD,SESSION,IP).proof();}
    void fails(HttpStatus status,Runnable action){assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode()).isEqualTo(status));}
    private MockHttpServletRequestBuilder loginRequest() {
        return post("/api/v1/auth/login").with(request -> {
            request.setRemoteAddr(loginSource);
            return request;
        });
    }

    MockHttpSession login(String email,String password)throws Exception {
        return (MockHttpSession)mvc.perform(loginRequest().contentType("application/json")
                .content(mapper.writeValueAsString(Map.of("email",email,"password",password))))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }
    @Test void passwordAndExplicitAcknowledgementRequired() {
        fails(HttpStatus.BAD_REQUEST,()->lifecycle.withdraw(id,0,"wrong",true,IP));
        fails(HttpStatus.BAD_REQUEST,()->lifecycle.withdraw(id,0,PASSWORD,false,IP));
        assertThat(state()).isEqualTo("ACTIVE");
    }
    @Test void withdrawalEndsAllSessionsAndNormalLoginCannotRestore()throws Exception {
        var a=login(EMAIL,PASSWORD);var b=login(EMAIL,PASSWORD);
        var response=mvc.perform(post("/api/v1/me/withdrawal").session(a).with(csrf()).with(r->{r.setRemoteAddr("lifecycle-it-http");return r;})
                .contentType("application/json").content(mapper.writeValueAsString(Map.of("password",PASSWORD,"acknowledged",true))))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andReturn();
        assertThat(mapper.readTree(response.getResponse().getContentAsString()).path("deletionDueAt").asText()).isEqualTo(now.get().plusSeconds(604800).toString());
        assertThat(a.isInvalid()).isTrue();
        mvc.perform(get("/api/v1/me/profile").session(b)).andExpect(status().isUnauthorized());
        mvc.perform(loginRequest().contentType("application/json").content(mapper.writeValueAsString(Map.of("email",EMAIL,"password",PASSWORD))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACCOUNT_RECOVERY_REQUIRED"));
        assertThat(state()).isEqualTo("WITHDRAWN");
    }
    @Test void recoveryRoutingRequiresCorrectCredentialsAndNeverCreatesAuthentication()throws Exception {
        withdraw();
        for(String email:List.of(EMAIL,"lifecycle-it-missing@example.test")) {
            mvc.perform(loginRequest().contentType("application/json")
                    .content(mapper.writeValueAsString(Map.of("email",email,"password","incorrect-password"))))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").doesNotExist())
                    .andExpect(jsonPath("$.message").value("이메일 또는 비밀번호가 올바르지 않습니다."));
        }
        var attempt=mvc.perform(loginRequest().contentType("application/json")
                .content(mapper.writeValueAsString(Map.of("email",EMAIL,"password",PASSWORD))))
                .andExpect(status().isConflict()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.code").value("ACCOUNT_RECOVERY_REQUIRED")).andReturn();
        var session=(MockHttpSession)attempt.getRequest().getSession(false);
        if(session!=null) assertThat(session.getAttribute("SPRING_SECURITY_CONTEXT")).isNull();
        mvc.perform(get("/api/v1/auth/me")).andExpect(jsonPath("$.authenticated").value(false));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_recovery_challenge WHERE user_id=?",Integer.class,id)).isZero();
        assertThat(state()).isEqualTo("WITHDRAWN");
    }
    @Test void recoveryRoutingStopsAtTheExactDeadline()throws Exception {
        withdraw();advance(604799);
        mvc.perform(loginRequest().contentType("application/json")
                .content(mapper.writeValueAsString(Map.of("email",EMAIL,"password",PASSWORD))))
                .andExpect(status().isConflict());
        for(int seconds:List.of(1,1)) {
            advance(seconds);
            mvc.perform(loginRequest().contentType("application/json")
                    .content(mapper.writeValueAsString(Map.of("email",EMAIL,"password",PASSWORD))))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").doesNotExist());
        }
        assertThat(state()).isEqualTo("WITHDRAWN");
    }
    @Test void activeLoginStillSucceedsWithoutRecoveryRouting()throws Exception {
        mvc.perform(loginRequest().contentType("application/json")
                .content(mapper.writeValueAsString(Map.of("email",EMAIL,"password",PASSWORD))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(EMAIL))
                .andExpect(jsonPath("$.code").doesNotExist());
        assertThat(state()).isEqualTo("ACTIVE");
    }
    @Test void recoveryNeedsExplicitChoiceAndIsSessionBoundAndSingleUse()throws Exception {
        withdraw();String proof=proof();
        assertThat(state()).isEqualTo("WITHDRAWN");
        fails(HttpStatus.BAD_REQUEST,()->lifecycle.restore(proof,SESSION,false,IP));
        fails(HttpStatus.BAD_REQUEST,()->lifecycle.restore(proof,"another-session",true,IP));
        lifecycle.restore(proof,SESSION,true,IP);assertThat(state()).isEqualTo("ACTIVE");
        fails(HttpStatus.BAD_REQUEST,()->lifecycle.restore(proof,SESSION,true,IP));
        mvc.perform(get("/api/v1/auth/me")).andExpect(jsonPath("$.authenticated").value(false));
        login(EMAIL,PASSWORD);
    }
    @Test void recoveryWorksImmediatelyBeforeSevenDaysButNotAtOrAfterBoundary() {
        Instant due=withdraw();advance(604799);String proof=proof();lifecycle.restore(proof,SESSION,true,IP);
        assertThat(state()).isEqualTo("ACTIVE");
        withdraw();advance(604799);String second=proof();advance(1);
        fails(HttpStatus.BAD_REQUEST,()->lifecycle.restore(second,SESSION,true,IP));
        fails(HttpStatus.BAD_REQUEST,()->proof());advance(1);fails(HttpStatus.BAD_REQUEST,()->proof());
        assertThat(due).isEqualTo(Instant.parse("2026-12-08T12:00:00Z"));
    }
    @Test void recoveryProofExpiresAfterFiveMinutesAndReissueRevokesOldProof() {
        withdraw();String first=proof();String second=proof();
        fails(HttpStatus.BAD_REQUEST,()->lifecycle.restore(first,SESSION,true,IP));
        advance(300);fails(HttpStatus.BAD_REQUEST,()->lifecycle.restore(second,SESSION,true,IP));
        String fresh=proof();lifecycle.restore(fresh,SESSION,true,IP);
    }
    @Test void passwordResetDuringGraceDoesNotCancelWithdrawal()throws Exception {
        withdraw();resets.request(EMAIL,IP);resets.processPending();
        String token=resetLink.get().substring(resetLink.get().indexOf("#token=")+7);
        resets.reset(token,"lifecycle-it-new-password",IP);
        assertThat(state()).isEqualTo("WITHDRAWN");
        mvc.perform(loginRequest().contentType("application/json").content(mapper.writeValueAsString(Map.of("email",EMAIL,"password","lifecycle-it-new-password"))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACCOUNT_RECOVERY_REQUIRED"));
        var result=lifecycle.authenticateRecovery(EMAIL,"lifecycle-it-new-password",SESSION,IP);
        lifecycle.restore(result.proof(),SESSION,true,IP);login(EMAIL,"lifecycle-it-new-password");
    }
    @Test void expiryRejectsPasswordResetEvenWhenCleanupIsDelayed() {
        withdraw();advance(604799);resets.request(EMAIL,IP);resets.processPending();
        String token=resetLink.get().substring(resetLink.get().indexOf("#token=")+7);advance(1);
        fails(HttpStatus.BAD_REQUEST,()->resets.reset(token,"lifecycle-it-new-password",IP));
        assertThat(state()).isEqualTo("WITHDRAWN");
    }
    @Test void emailPossessionRequiredBeforeSignupShowsRecoveryRoute() {
        signup.request(EMAIL,IP);assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM signup_email_challenge WHERE email=?",Integer.class,EMAIL)).isEqualTo(1);
        withdraw();advance(60);signup.request(EMAIL,IP);
        String proof=signup.confirm(EMAIL,code.get());
        fails(HttpStatus.CONFLICT,()->signup.register(EMAIL,"unrelated-new-password",proof));
        assertThat(state()).isEqualTo("WITHDRAWN");assertThat(jdbc.queryForObject("SELECT id FROM app_user WHERE email=?",Long.class,EMAIL)).isEqualTo(id);
    }
    @Test void expiredSignupCreatesNewIdentityWithoutOldProfileOrEntitlement() {
        jdbc.update("INSERT INTO user_profile(user_id,region_code) VALUES(?,'SEOUL')",id);
        jdbc.update("INSERT INTO briefing_test_access VALUES(?,true,'lifecycle-it',CURRENT_TIMESTAMP)",id);
        withdraw();advance(604800);signup.request(EMAIL,IP);
        String proof=signup.confirm(EMAIL,code.get());signup.register(EMAIL,PASSWORD,proof);
        long replacement=jdbc.queryForObject("SELECT id FROM app_user WHERE email=?",Long.class,EMAIL);
        assertThat(replacement).isNotEqualTo(id);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_profile WHERE user_id=?",Integer.class,replacement)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM briefing_test_access WHERE user_id=?",Integer.class,replacement)).isZero();
    }
    @Test void boundarySignupConsumesNewProofThenErasesOldIdentityAtomically()throws Exception {
        withdraw();advance(604799);signup.request(EMAIL,IP);String proof=signup.confirm(EMAIL,code.get());advance(1);
        race(()->signup.register(EMAIL,PASSWORD,proof),()->signup.register(EMAIL,PASSWORD,proof),true);
        assertThat(jdbc.queryForObject("SELECT id FROM app_user WHERE email=?",Long.class,EMAIL)).isNotEqualTo(id);
    }
    @Test void finalErasureDeletesSnapshotsAddressesTokensButPreservesPublicPolicyAndOtherAccess() {
        long policy=jdbc.queryForObject("SELECT MIN(id) FROM policy",Long.class);
        long policies=jdbc.queryForObject("SELECT COUNT(*) FROM policy",Long.class);
        jdbc.update("INSERT INTO user_profile(user_id,region_code) VALUES(?,'SEOUL')",id);
        jdbc.update("INSERT INTO policy_bookmark(user_id,policy_id) VALUES(?,?)",id,policy);
        long simulation=jdbc.queryForObject("INSERT INTO simulation(user_id,event_type) VALUES(?,'LIFECYCLE_IT') RETURNING id",Long.class,id);
        jdbc.update("INSERT INTO simulation_profile VALUES(?,'{\"regionCode\":\"SEOUL\"}'::jsonb,'{}'::jsonb)",simulation);
        jdbc.update("INSERT INTO account_email_change_notice(id,user_id,recipient_email,new_email,status,created_at) VALUES(?,?,?,?,'SENT',CURRENT_TIMESTAMP)",UUID.randomUUID(),id,EMAIL,OTHER);
        jdbc.update("INSERT INTO briefing_test_access VALUES(?,true,?,CURRENT_TIMESTAMP)",otherId,EMAIL);
        jdbc.update("INSERT INTO admin_review(policy_id,reason,assigned_user_id) VALUES(?,'LIFECYCLE_IT',?)",policy,id);
        withdraw();advance(604800);lifecycle.purgeExpiredForUser(id);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM app_user WHERE id=?",Integer.class,id)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM simulation WHERE id=?",Integer.class,simulation)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM simulation_profile WHERE simulation_id=?",Integer.class,simulation)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account_email_change_notice WHERE user_id=?",Integer.class,id)).isZero();
        assertThat(jdbc.queryForObject("SELECT enabled FROM briefing_test_access WHERE user_id=?",Boolean.class,otherId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT updated_by FROM briefing_test_access WHERE user_id=?",String.class,otherId)).doesNotContain(EMAIL);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM policy",Long.class)).isEqualTo(policies);
        assertThat(ledger.entries()).anyMatch(entry->entry.userId()==id);
    }
    @Test void independentLedgerErasesAccountRestoredFromOldDatabaseBackup() {
        var original=jdbc.queryForMap("SELECT * FROM app_user WHERE id=?",id);
        withdraw();advance(604800);lifecycle.purgeExpiredForUser(id);
        jdbc.update("INSERT INTO app_user(id,email,password_hash,role,created_at,updated_at) VALUES(?,?,?,'ROLE_USER',?,?)",id,EMAIL,original.get("password_hash"),original.get("created_at"),original.get("updated_at"));
        jdbc.update("INSERT INTO user_profile(user_id,region_code) VALUES(?,'SEOUL')",id);
        lifecycle.replayErasureLedger();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM app_user WHERE id=?",Integer.class,id)).isZero();
        accounts.register(EMAIL,PASSWORD);lifecycle.replayErasureLedger();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM app_user WHERE email=?",Integer.class,EMAIL)).isEqualTo(1);
    }
    @Test void ledgerFailurePreventsDeletionAndExpiredRecoveryRemainsBlocked() {
        withdraw();advance(604800);
        doThrow(new IllegalStateException("ledger unavailable")).when(ledger).record(anyLong(),any(),any());
        assertThatThrownBy(()->lifecycle.purgeExpiredForUser(id)).isInstanceOf(IllegalStateException.class);
        assertThat(state()).isEqualTo("WITHDRAWN");fails(HttpStatus.BAD_REQUEST,()->proof());
    }
    @Test void withdrawalCancelsScheduledMailPreservesGraceDataAndDoesNotReviveReservations() {
        UUID report=UUID.randomUUID(),delivery=UUID.randomUUID();
        jdbc.update("INSERT INTO user_profile(user_id,region_code) VALUES(?,'SEOUL')",id);
        jdbc.update("INSERT INTO personal_briefing(id,user_id,status,created_at,profile_snapshot,report_payload) VALUES(?,?,'COMPLETED',CURRENT_TIMESTAMP,'{}'::jsonb,'{}'::jsonb)",report,id);
        jdbc.update("INSERT INTO personal_briefing_email_delivery(id,user_id,briefing_id,request_id,recipient_email,consented_at,scheduled_at,status,created_at) VALUES(?,?,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'SENDING',CURRENT_TIMESTAMP)",delivery,id,report,UUID.randomUUID(),EMAIL);
        fails(HttpStatus.CONFLICT,()->withdraw());assertThat(state()).isEqualTo("ACTIVE");
        jdbc.update("UPDATE personal_briefing_email_delivery SET status='SCHEDULED' WHERE id=?",delivery);withdraw();
        assertThat(jdbc.queryForObject("SELECT status FROM personal_briefing_email_delivery WHERE id=?",String.class,delivery)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT region_code FROM user_profile WHERE user_id=?",String.class,id)).isEqualTo("SEOUL");
        lifecycle.restore(proof(),SESSION,true,IP);
        assertThat(jdbc.queryForObject("SELECT status FROM personal_briefing_email_delivery WHERE id=?",String.class,delivery)).isEqualTo("CANCELLED");
    }
    @Test void missingIndependentLedgerBlocksApiAccess()throws Exception {
        doReturn(false).when(ledger).available();
        mvc.perform(get("/api/v1/policies")).andExpect(status().isServiceUnavailable());
    }
    @Test void concurrentRestoresHaveOneWinnerAndDeletionCannotWinBeforeDeadline()throws Exception {
        withdraw();String proof=proof();race(()->lifecycle.restore(proof,SESSION,true,IP),()->lifecycle.restore(proof,SESSION,true,IP),true);
        lifecycle.purgeExpiredForUser(id);assertThat(state()).isEqualTo("ACTIVE");
    }
    @Test void concurrentRestoreAtDeadlineFailsAndCleanupErasesAccount()throws Exception {
        withdraw();advance(604799);String proof=proof();advance(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var restore=pool.submit(()->{try{lifecycle.restore(proof,SESSION,true,IP);return true;}catch(ResponseStatusException e){return false;}});
            var purge=pool.submit(()->lifecycle.purgeExpiredForUser(id));
            assertThat(restore.get(20,TimeUnit.SECONDS)).isFalse();purge.get(20,TimeUnit.SECONDS);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM app_user WHERE id=?",Integer.class,id)).isZero();
    }
    @Test void csrfAndRecoveryErrorPrivacyAndPersistentAttemptLimits()throws Exception {
        var session=login(EMAIL,PASSWORD);
        mvc.perform(post("/api/v1/me/withdrawal").session(session).contentType("application/json").content(mapper.writeValueAsString(Map.of("password",PASSWORD,"acknowledged",true))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/auth/recovery/authenticate").contentType("application/json").content(mapper.writeValueAsString(Map.of("email",EMAIL,"password",PASSWORD))))
                .andExpect(status().isForbidden());
        fails(HttpStatus.BAD_REQUEST,()->proof());withdraw();
        for(int i=0;i<9;i++) fails(HttpStatus.BAD_REQUEST,()->lifecycle.authenticateRecovery(EMAIL,"wrong",SESSION,IP));
        fails(HttpStatus.TOO_MANY_REQUESTS,()->proof());
        assertThat(state()).isEqualTo("WITHDRAWN");
    }
    private void race(Runnable a,Runnable b,boolean exactlyOne)throws Exception {
        var start=new CountDownLatch(1);try(var pool=Executors.newFixedThreadPool(2)){
            Callable<Boolean> x=()->{start.await();try{a.run();return true;}catch(ResponseStatusException e){return false;}};
            Callable<Boolean> y=()->{start.await();try{b.run();return true;}catch(ResponseStatusException e){return false;}};
            var first=pool.submit(x);var second=pool.submit(y);start.countDown();
            assertThat(List.of(first.get(20,TimeUnit.SECONDS),second.get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
        }
    }
}
