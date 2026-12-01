package io.aidlink.user;

import com.fasterxml.jackson.databind.JsonNode;
import io.aidlink.user.application.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"aidlink.redis.enabled=false", "aidlink.account.reset-initial-delay-ms=3600000",
        "aidlink.account.public-base-url=http://localhost:3004", "aidlink.account.mail.enabled=true",
        "aidlink.account.mail.from=sender@aidlink.test", "aidlink.account.mail.allowed-recipients=reset-owner@example.test",
        "spring.mail.host=127.0.0.1", "spring.mail.port=${AIDLINK_TEST_SMTP_PORT:11025}", "spring.mail.properties.mail.smtp.auth=false",
        "spring.mail.properties.mail.smtp.starttls.enable=false", "spring.mail.properties.mail.smtp.starttls.required=false"})
@ActiveProfiles("postgres")
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named="AIDLINK_RESET_DB_TEST", matches="true")
class PasswordResetPostgresTest {
    static final String EMAIL="reset-owner@example.test", MISSING="reset-missing@example.test";
    @Autowired PasswordResetService reset;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserAccountOperations accounts;
    @Autowired PasswordEncoder passwords;
    @Autowired MockMvc mvc;
    @Autowired io.aidlink.user.infrastructure.jpa.AppUserJpaRepository users;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @MockitoSpyBean AccountVerificationMailGateway mail;
    @MockitoSpyBean Clock clock;
    final AtomicReference<Instant> now = new AtomicReference<>();
    final AtomicReference<String> link = new AtomicReference<>();

    @BeforeEach void setup() {
        jdbc.update("DELETE FROM password_reset_request WHERE email IN (?,?) OR email LIKE 'missing-%@example.test'",EMAIL,MISSING);
        jdbc.update("DELETE FROM password_reset_token WHERE email IN (?,?)",EMAIL,MISSING);
        // Restrict setup to this suite's synthetic buckets; never clear other users' requests/limits.
        for(String value:List.of(EMAIL,MISSING,"ip","127.0.0.1","shared-ip","bad-ip","parallel","new-ip",
                "other-0","other-1","other-2","other-3")) {
            jdbc.update("DELETE FROM password_reset_rate WHERE bucket IN ('email:'||encode(sha256(?::bytea),'hex'),"
                    + "'request-ip:'||encode(sha256(?::bytea),'hex'),'submit-ip:'||encode(sha256(?::bytea),'hex'))",value,value,value);
        }
        for(int i=0;i<10;i++) jdbc.update("DELETE FROM password_reset_rate WHERE bucket='email:'||encode(sha256(?::bytea),'hex')",
                "missing-"+i+"@example.test");
        jdbc.update("DELETE FROM app_user WHERE email=?", EMAIL);
        now.set(Instant.parse("2026-12-01T00:00:00Z"));
        when(clock.instant()).thenAnswer(i -> now.get());
        doAnswer(i -> {link.set(i.getArgument(1)); return i.callRealMethod();})
                .when(mail).sendPasswordReset(anyString(),anyString());
        accounts.register(EMAIL,"old-password");
    }
    void advance(long seconds) { now.set(now.get().plusSeconds(seconds)); }
    String issue() { reset.request(EMAIL,"ip"); reset.processPending(); return token(); }
    String token() { return link.get().substring(link.get().indexOf("#token=")+7); }
    void invalid(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }
    void limited(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
    }
    MockHttpSession login(String password) throws Exception {
        return (MockHttpSession) mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content("{\"email\":\""+EMAIL+"\",\"password\":\""+password+"\"}"))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }

    @Test void requestHasIdenticalHttpResponseAndDefersSmtpForMissingAndExistingAccounts() throws Exception {
        for (String email : List.of(EMAIL, MISSING)) {
            mvc.perform(post("/api/v1/auth/password-reset/request").with(csrf()).contentType("application/json")
                    .content("{\"email\":\""+email+"\"}")).andExpect(status().isNoContent())
                    .andExpect(content().string("")).andExpect(header().string("Cache-Control","no-store"));
        }
        verify(mail,never()).sendPasswordReset(anyString(),anyString());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM password_reset_request",Integer.class)).isEqualTo(2);
        reset.processPending();
        verify(mail).sendPasswordReset(eq(EMAIL),anyString());
        verify(mail,never()).sendPasswordReset(eq(MISSING),anyString());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM password_reset_request",Integer.class)).isZero();
    }

    @Test void smtpLinkUsesTrustedOriginFragmentAndOnlyHashIsStored() {
        var client=RestClient.create("http://127.0.0.1:18025");
        client.delete().uri("/api/v1/messages").retrieve().toBodilessEntity();
        String token=issue();
        assertThat(token).matches("[a-f0-9]{64}");
        assertThat(link.get()).startsWith("http://localhost:3004/auth/reset-password#token=");
        assertThat(jdbc.queryForObject("SELECT token_hash FROM password_reset_token WHERE email=?",String.class,EMAIL))
                .hasSize(64).isNotEqualTo(token);
        JsonNode messages=client.get().uri("/api/v1/messages").retrieve().body(JsonNode.class);
        assertThat(messages.path("messages").size()).isEqualTo(1);
        String id=messages.path("messages").get(0).path("ID").asText();
        JsonNode message=client.get().uri("/api/v1/message/"+id).retrieve().body(JsonNode.class);
        assertThat(message.path("Subject").asText()).contains("비밀번호 재설정");
        assertThat(message.path("Text").asText()).contains(link.get(),"15분").doesNotContain("old-password");
    }

    @Test void resetInvalidatesTwoSessionsAndAllRelatedTokensAndRequiresManualLogin() throws Exception {
        var a=login("old-password"); var b=login("old-password");
        String token=issue();
        mvc.perform(get("/api/v1/auth/me").session(a)).andExpect(jsonPath("$.authenticated").value(true));
        mvc.perform(get("/api/v1/auth/me").session(b)).andExpect(jsonPath("$.authenticated").value(true));
        Long id=jdbc.queryForObject("SELECT id FROM app_user WHERE email=?",Long.class,EMAIL);
        jdbc.update("INSERT INTO email_verification_token(user_id,token_hash,expires_at,created_at) VALUES(?,?,?,?)",
                id,"a".repeat(64), java.sql.Timestamp.from(now.get().plusSeconds(900)),java.sql.Timestamp.from(now.get()));
        mvc.perform(post("/api/v1/auth/password-reset/confirm").with(csrf()).contentType("application/json")
                .content("{\"token\":\""+token+"\",\"password\":\"new-password\"}"))
                .andExpect(status().isNoContent()).andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(get("/api/v1/me/profile").session(a)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").session(b)).andExpect(jsonPath("$.authenticated").value(false));
        assertThat(a.isInvalid()).isTrue(); assertThat(b.isInvalid()).isTrue();
        mvc.perform(get("/api/v1/auth/me")).andExpect(jsonPath("$.authenticated").value(false));
        mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content("{\"email\":\""+EMAIL+"\",\"password\":\"old-password\"}")).andExpect(status().isUnauthorized());
        login("new-password");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM email_verification_token WHERE user_id=?",Integer.class,id)).isZero();
        assertThat(jdbc.queryForObject("SELECT credential_version FROM app_user WHERE id=?",Long.class,id)).isEqualTo(1L);
        invalid(() -> reset.reset(token,"another-password","ip"));
    }

    @Test void expiryRejectsExactBoundaryAndAfterButAcceptsImmediatelyBefore() {
        String token=issue(); advance(899); reset.reset(token,"new-password","ip");
        advance(60); token=issue(); advance(900); String expired=token;
        invalid(() -> reset.reset(expired,"newer-password","ip"));
        advance(1); invalid(() -> reset.reset(expired,"newer-password","ip"));
    }

    @Test void reissueImmediatelyRevokesOldLinkBeforeNewMailIsDelivered() {
        String old=issue(); advance(60); reset.request(EMAIL,"ip");
        invalid(() -> reset.reset(old,"new-password","ip"));
        reset.processPending(); String replacement=token();
        assertThat(replacement).isNotEqualTo(old);
        reset.reset(replacement,"new-password","ip");
    }

    @Test void concurrentSubmissionHasExactlyOneWinner() throws Exception {
        String token=issue(); var start=new CountDownLatch(1);
        Callable<Boolean> task=()->{ start.await(); try {reset.reset(token,"new-password","parallel"); return true;}
            catch(ResponseStatusException e) {return false;} };
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(task); var b=pool.submit(task); start.countDown();
            assertThat(List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
        }
        assertThat(jdbc.queryForObject("SELECT credential_version FROM app_user WHERE email=?",Long.class,EMAIL)).isEqualTo(1L);
    }

    @Test void cooldownHourlyLimitsAndIpLimitsPersistWithoutRevealingAccount() {
        issue(); reset.request(EMAIL,"ip"); reset.processPending();
        verify(mail,times(1)).sendPasswordReset(eq(EMAIL),anyString());
        for(int i=0;i<4;i++) {advance(60); reset.request(EMAIL,"other-"+i); reset.processPending();}
        advance(60); reset.request(EMAIL,"new-ip"); reset.processPending();
        verify(mail,times(5)).sendPasswordReset(eq(EMAIL),anyString());
        for(int i=0;i<10;i++) reset.request("missing-"+i+"@example.test","shared-ip");
        limited(()->reset.request(MISSING,"shared-ip"));
        advance(3600); reset.request(EMAIL,"ip"); reset.processPending();
        verify(mail,times(6)).sendPasswordReset(eq(EMAIL),anyString());
    }

    @Test void failedSubmissionLimitPersistsAcrossBadTokensAndResetsAtBoundary() {
        for(int i=0;i<20;i++) invalid(()->reset.reset("b".repeat(64),"new-password","bad-ip"));
        String token=issue(); limited(()->reset.reset(token,"new-password","bad-ip"));
        advance(3600); invalid(()->reset.reset(token,"new-password","bad-ip")); // token expired
        assertThat(jdbc.queryForObject("SELECT requests FROM password_reset_rate WHERE bucket LIKE 'submit-ip:%'",Integer.class)).isEqualTo(1);
    }

    @Test void smtpFailureDiscardsTokenAndJobWithoutRetryAndKeepsLimitsAndPassword() {
        doThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY,"uncertain"))
                .when(mail).sendPasswordReset(anyString(),anyString());
        reset.request(EMAIL,"ip"); reset.processPending(); reset.processPending();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM password_reset_token",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM password_reset_request",Integer.class)).isZero();
        reset.request(EMAIL,"ip"); reset.processPending();
        verify(mail,times(1)).sendPasswordReset(eq(EMAIL),anyString());
        assertThat(passwords.matches("old-password",accounts.loadUserByUsername(EMAIL).getPassword())).isTrue();
    }

    @Test void csrfAndPurposeIsolationAndPasswordByteLimitAreEnforced() throws Exception {
        String token=issue();
        mvc.perform(post("/api/v1/auth/password-reset/request").contentType("application/json")
                .content("{\"email\":\""+EMAIL+"\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/auth/password-reset/confirm").contentType("application/json")
                .content("{\"token\":\""+token+"\",\"password\":\"new-password\"}")).andExpect(status().isForbidden());
        invalid(()->reset.reset("a".repeat(48),"new-password","ip"));
        invalid(()->reset.reset(token,"가".repeat(25),"ip"));
        reset.reset(token,"가".repeat(24),"ip");
    }

    @Test void cleanupDeletesExpiredDataAndOldJobsCannotSendAfterRestart() {
        issue(); advance(60); reset.request(EMAIL,"ip"); advance(900); reset.processPending();
        verify(mail,times(1)).sendPasswordReset(eq(EMAIL),anyString());
        advance(86401); reset.cleanupExpired();
        for(String table:List.of("password_reset_request","password_reset_rate","password_reset_token"))
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class)).isZero();
    }

    @Test void sessionVersionSurvivesServiceReconstructionAndRejectsStaleLoginSnapshot() {
        var principal=accounts.loadUserByUsername(EMAIL); String token=issue();
        reset.reset(token,"new-password","ip");
        var reloaded=new io.aidlink.security.SessionVersionService(jdbc);
        assertThat(reloaded.current(principal)).isFalse();
        assertThat(reloaded.current(accounts.loadUserByUsername(EMAIL))).isTrue();
    }

    @Test void concurrentEmailVerificationCannotOverwriteResetPasswordOrSessionVersion() throws Exception {
        String token=issue();
        try(var pool=Executors.newSingleThreadExecutor()) {
            new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                var stale=users.findByEmailIgnoreCase(EMAIL).orElseThrow();
                try { pool.submit(() -> reset.reset(token,"new-password","ip")).get(20,TimeUnit.SECONDS); }
                catch(Exception exception) { throw new IllegalStateException(exception); }
                stale.markEmailVerified(now.get());
                users.flush();
            });
        }
        assertThat(passwords.matches("new-password",accounts.loadUserByUsername(EMAIL).getPassword())).isTrue();
        assertThat(jdbc.queryForObject("SELECT credential_version FROM app_user WHERE email=?",Long.class,EMAIL)).isEqualTo(1L);
    }
}
