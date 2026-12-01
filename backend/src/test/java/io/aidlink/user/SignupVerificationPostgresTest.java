package io.aidlink.user;

import io.aidlink.user.application.*;
import io.aidlink.user.infrastructure.jpa.AppUserJpaRepository;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"aidlink.redis.enabled=false", "aidlink.security.registration-enabled=true",
        "aidlink.account.mail.enabled=true", "aidlink.account.mail.from=sender@aidlink.test",
        "aidlink.account.mail.allowed-recipients=signup-owner@example.test,signup-other@example.test",
        "spring.mail.host=127.0.0.1", "spring.mail.port=${AIDLINK_TEST_SMTP_PORT:11025}", "spring.mail.properties.mail.smtp.auth=false",
        "spring.mail.properties.mail.smtp.starttls.enable=false", "spring.mail.properties.mail.smtp.starttls.required=false"})
@ActiveProfiles("postgres")
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named="AIDLINK_SIGNUP_DB_TEST",matches="true")
class SignupVerificationPostgresTest {
    private static final String EMAIL="signup-owner@example.test", OTHER="signup-other@example.test";
    @Autowired SignupVerificationService signup;
    @Autowired JdbcTemplate jdbc;
    @Autowired AppUserJpaRepository users;
    @Autowired UserAccountOperations accounts;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder passwords;
    @Autowired MockMvc mvc;
    @MockitoSpyBean AccountVerificationMailGateway mail;
    @MockitoSpyBean Clock clock;
    private final AtomicReference<Instant> now=new AtomicReference<>();
    private final AtomicReference<String> code=new AtomicReference<>();

    @BeforeEach void setup() {
        jdbc.update("DELETE FROM app_user WHERE email IN (?,?)",EMAIL,OTHER);
        jdbc.update("DELETE FROM signup_email_challenge WHERE email IN (?,?)",EMAIL,OTHER);
        for(String email:java.util.List.of(EMAIL,OTHER))
            jdbc.update("DELETE FROM signup_email_rate WHERE bucket='email:'||encode(sha256(?::bytea),'hex')",email);
        var ips=new java.util.ArrayList<>(java.util.List.of("127.0.0.1","ip","ip2","same-ip","new-ip"));
        for(int i=0;i<4;i++) ips.add("different-ip-"+i);
        for(String ip:ips) jdbc.update("DELETE FROM signup_email_rate WHERE bucket='ip:'||encode(sha256(?::bytea),'hex')",ip);
        now.set(Instant.parse("2026-11-29T06:00:00Z"));
        when(clock.instant()).thenAnswer(i->now.get());
        doAnswer(i->{code.set(i.getArgument(1));return i.callRealMethod();}).when(mail).send(anyString(),anyString());
    }
    private void advance(long seconds) { now.set(now.get().plusSeconds(seconds)); }
    private String proof() { signup.request(EMAIL,"127.0.0.1");return signup.confirm(EMAIL,code.get()); }
    private void invalid(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }
    private void limited(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
    }

    @Test void mailPossessionRequiredBeforeAccountCreationAndLogin() throws Exception {
        signup.request("  SIGNUP-OWNER@EXAMPLE.TEST  ","127.0.0.1");
        assertThat(users.existsByEmailIgnoreCase(EMAIL)).isFalse();
        assertThat(jdbc.queryForObject("SELECT code_hash FROM signup_email_challenge WHERE email=?",String.class,EMAIL)).isNotEqualTo(code.get());
        mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content("{\"email\":\""+EMAIL+"\",\"password\":\"safe-password\"}")).andExpect(status().isUnauthorized());
        String result=signup.confirm(EMAIL,code.get());
        invalid(()->signup.confirm(EMAIL,code.get()));
        invalid(()->signup.register(OTHER,"safe-password",result));
        signup.register(EMAIL,"safe-password",result);
        assertThat(users.findByEmailIgnoreCase(EMAIL).orElseThrow().isEmailVerified()).isTrue();
        invalid(()->signup.register(EMAIL,"safe-password",result));
        mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content("{\"email\":\""+EMAIL+"\",\"password\":\"safe-password\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(EMAIL));
    }

    @Test void actualSmtpMessageContainsSignupCodeAndNoPassword() {
        var mailpit=RestClient.create(System.getenv().getOrDefault("AIDLINK_TEST_MAILPIT_URL","http://127.0.0.1:18025"));
        var before=mailpit.get().uri("/api/v1/messages?limit=100").retrieve().body(com.fasterxml.jackson.databind.JsonNode.class);
        var known=new java.util.HashSet<String>();
        before.path("messages").forEach(message->known.add(message.path("ID").asText()));
        signup.request(EMAIL,"127.0.0.1");
        var list=mailpit.get().uri("/api/v1/messages?limit=100").retrieve().body(com.fasterxml.jackson.databind.JsonNode.class);
        var arrivals=new java.util.ArrayList<String>();
        list.path("messages").forEach(message->{
            if(!known.contains(message.path("ID").asText()) && EMAIL.equals(message.path("To").path(0).path("Address").asText()))
                arrivals.add(message.path("ID").asText());
        });
        assertThat(arrivals).hasSize(1);
        assertThat(code.get()).matches("[0-9]{6}");
        String id=arrivals.getFirst();
        var message=mailpit.get().uri("/api/v1/message/"+id).retrieve().body(com.fasterxml.jackson.databind.JsonNode.class);
        assertThat(message.path("Text").asText()).contains(code.get(),"15분").doesNotContain("safe-password");
        assertThat(message.path("Subject").asText()).contains("회원가입");
    }

    @Test void resendRevokesOldCodeAndAnyConfirmedProof() {
        signup.request(EMAIL,"ip");String old=code.get();
        advance(60);signup.request(EMAIL,"ip");String replacement=code.get();
        invalid(()->signup.confirm(EMAIL,old));
        String proof=signup.confirm(EMAIL,replacement);
        advance(60);signup.request(EMAIL,"ip");
        invalid(()->signup.register(EMAIL,"safe-password",proof));
    }

    @Test void expiryBoundaryIsExclusiveForCodeAndProof() {
        signup.request(EMAIL,"ip");String old=code.get();advance(900);
        invalid(()->signup.confirm(EMAIL,old));
        signup.request(EMAIL,"ip");String proof=signup.confirm(EMAIL,code.get());advance(600);
        invalid(()->signup.register(EMAIL,"safe-password",proof));
    }

    @Test void failedAttemptsAreCommittedAndFifthFailureLocksCode() {
        signup.request(EMAIL,"ip");
        String wrong=code.get().equals("000000")?"999999":"000000";
        for(int i=0;i<5;i++) invalid(()->signup.confirm(EMAIL,wrong));
        assertThat(jdbc.queryForObject("SELECT attempts FROM signup_email_challenge WHERE email=?",Integer.class,EMAIL)).isEqualTo(5);
        invalid(()->signup.confirm(EMAIL,code.get()));
        advance(60);signup.request(EMAIL,"ip");signup.confirm(EMAIL,code.get());
    }

    @Test void cooldownAndHourlyEmailLimitPersistAcrossRequests() {
        signup.request(EMAIL,"ip");limited(()->signup.request(EMAIL,"ip"));
        for(int i=0;i<4;i++){advance(60);signup.request(EMAIL,"different-ip-"+i);}
        advance(60);limited(()->signup.request(EMAIL,"new-ip"));
        advance(3600);signup.request(EMAIL,"ip");
    }

    @Test void ipLimitAppliesAcrossEmailAddresses() {
        for(int i=0;i<10;i++){signup.request(i%2==0?EMAIL:OTHER,"same-ip");advance(60);}
        limited(()->signup.request(EMAIL,"same-ip"));
        advance(3600-600); // Email buckets and IP bucket reset at the exact window boundary.
        signup.request(EMAIL,"same-ip");
        assertThat(jdbc.queryForObject("SELECT MAX(requests) FROM signup_email_rate WHERE bucket LIKE 'ip:%'",Integer.class)).isEqualTo(1);
    }

    @Test void smtpFailureInvalidatesChallengeButKeepsRateLimit() {
        doThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY,"delivery uncertain")).when(mail).send(anyString(),anyString());
        assertThatThrownBy(()->signup.request(EMAIL,"ip")).isInstanceOf(ResponseStatusException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM signup_email_challenge",Integer.class)).isZero();
        limited(()->signup.request(EMAIL,"ip"));
        assertThat(users.existsByEmailIgnoreCase(EMAIL)).isFalse();
    }

    @Test void duplicateExistingAccountCannotBeReplacedAndLegacyLoginStillWorks() throws Exception {
        String proof=proof();accounts.register(EMAIL,"old-password");
        assertThatThrownBy(()->signup.register(EMAIL,"new-password",proof)).isInstanceOfSatisfying(ResponseStatusException.class,
                e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(users.findByEmailIgnoreCase(EMAIL).orElseThrow().isEmailVerified()).isFalse();
        mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content("{\"email\":\""+EMAIL+"\",\"password\":\"old-password\"}")).andExpect(status().isOk());
    }

    @Test void concurrentRegistrationConsumesProofExactlyOnce() throws Exception {
        String proof=proof();var start=new CountDownLatch(1);
        Callable<Boolean> task=()->{start.await();try{signup.register(EMAIL,"safe-password",proof);return true;}catch(ResponseStatusException e){return false;}};
        try(var pool=Executors.newFixedThreadPool(2)){
            var a=pool.submit(task);var b=pool.submit(task);start.countDown();
            assertThat(java.util.List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
        }
        assertThat(users.findAll().stream().filter(u->u.getEmail().equals(EMAIL)).count()).isEqualTo(1);
    }

    @Test void csrfRequiredAndUnverifiedRegistrationRejectedThroughHttp() throws Exception {
        mvc.perform(post("/api/v1/auth/signup-email/request").contentType("application/json")
                .content("{\"email\":\""+EMAIL+"\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/auth/register").contentType("application/json")
                .content("{\"email\":\""+EMAIL+"\",\"password\":\"safe-password\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/signup-email/request").with(csrf()).contentType("application/json")
                .content("{\"email\":\""+EMAIL+"\"}")).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/auth/signup-email/confirm").with(csrf()).contentType("application/json")
                .content("{\"email\":\""+EMAIL+"\",\"code\":\""+code.get()+"\"}"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
    }

    @Test void oldRowsAreCleanedWithoutCreatingAnUnverifiedAccount() {
        signup.request(EMAIL,"ip");advance(900+86400+1);signup.cleanupExpired();signup.request(OTHER,"ip2");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM signup_email_challenge WHERE email=?",Integer.class,EMAIL)).isZero();
        assertThat(users.existsByEmailIgnoreCase(EMAIL)).isFalse();
    }

    @Test void confirmedProofCannotBeUsedAsMailCodeOrAcrossPurpose() {
        String proof=proof();
        invalid(()->signup.confirm(EMAIL,proof));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM email_verification_token WHERE user_id IN (SELECT id FROM app_user WHERE email IN (?,?))",Integer.class,EMAIL,OTHER)).isZero();
        signup.register(EMAIL,"safe-password",proof);
    }

    @Test void sixDigitCodePreservesLeadingZeroAndUsesSlowSaltedHash() {
        signup.request(EMAIL,"ip");
        assertThat(code.get()).matches("[0-9]{6}");
        String stored=jdbc.queryForObject("SELECT code_hash FROM signup_email_challenge WHERE email=?",String.class,EMAIL);
        assertThat(stored).startsWith("$2");
        assertThat(passwords.matches(code.get(),stored)).isTrue();
        jdbc.update("UPDATE signup_email_challenge SET code_hash=? WHERE email=?", passwords.encode("012345"), EMAIL);
        invalid(()->signup.confirm(EMAIL,"12345"));
        assertThat(signup.confirm(EMAIL,"012345")).matches("[a-f0-9]{48}");
    }

    @Test void unapprovedRecipientCannotTriggerSmtpOrStoreChallenge() {
        assertThatThrownBy(()->signup.request("not-allowed@example.test","ip"))
                .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM signup_email_challenge",Integer.class)).isZero();
    }

    @Test void concurrentCodeConfirmationsProduceOnlyOneProof() throws Exception {
        signup.request(EMAIL,"ip");String original=code.get();var start=new CountDownLatch(1);
        Callable<Boolean> task=()->{start.await();try{signup.confirm(EMAIL,original);return true;}catch(ResponseStatusException e){return false;}};
        try(var pool=Executors.newFixedThreadPool(2)){
            var a=pool.submit(task);var b=pool.submit(task);start.countDown();
            assertThat(java.util.List.of(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
        }
    }
}
