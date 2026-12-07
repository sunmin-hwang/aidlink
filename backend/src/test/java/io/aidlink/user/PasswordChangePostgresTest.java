package io.aidlink.user;

import io.aidlink.user.application.AccountLifecycleService;
import io.aidlink.user.application.UserAccountOperations;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.TaskManagementConfigUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"aidlink.redis.enabled=false", "aidlink.security.bootstrap-admin.enabled=false"})
@AutoConfigureMockMvc
@ActiveProfiles("postgres")
@Transactional
@EnabledIfEnvironmentVariable(named = "AIDLINK_RESET_DB_TEST", matches = "true")
class PasswordChangePostgresTest {
    private static final String ENDPOINT = "/api/v1/me/password-change";
    private static final String OLD_PASSWORD = "old-password";
    private static final String NEW_PASSWORD = "changed-from-profile";
    private final String email = "password-change-" + UUID.randomUUID() + "@example.test";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    @Autowired UserAccountOperations accounts;
    @MockitoBean AccountLifecycleService lifecycle;
    @MockitoBean(name = TaskManagementConfigUtils.SCHEDULED_ANNOTATION_PROCESSOR_BEAN_NAME)
    ScheduledAnnotationBeanPostProcessor scheduler;

    @BeforeEach
    void registerSyntheticAccount() {
        when(lifecycle.available()).thenReturn(true);
        accounts.register(email, OLD_PASSWORD);
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    void changesOnlyAfterReauthenticationAndInvalidatesSessionsAndPriorResetLinks() throws Exception {
        var first = login(OLD_PASSWORD);
        var second = login(OLD_PASSWORD);
        String body = changeBody(email.toUpperCase(Locale.ROOT), OLD_PASSWORD, NEW_PASSWORD);
        String oldToken = createResetToken();
        jdbc.update("INSERT INTO password_reset_request VALUES(?,?)", email, Timestamp.from(Instant.now()));

        mvc.perform(post(ENDPOINT).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(ENDPOINT).session(first).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        for (String invalid : List.of(changeBody("different-account@example.test", OLD_PASSWORD, NEW_PASSWORD),
                changeBody(email, "wrong-password", NEW_PASSWORD), changeBody(email, OLD_PASSWORD, "가".repeat(25)))) {
            mvc.perform(post(ENDPOINT).session(first).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(invalid))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/v1/auth/me").session(first)).andExpect(jsonPath("$.authenticated").value(true));
        mvc.perform(post(ENDPOINT).session(first).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNoContent()).andExpect(header().string("Cache-Control", "no-store"));

        entityManager.clear();
        mvc.perform(get("/api/v1/me/profile").session(first)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").session(second)).andExpect(jsonPath("$.authenticated").value(false));
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginBody(OLD_PASSWORD)))
                .andExpect(status().isUnauthorized());
        assertThat(login(NEW_PASSWORD)).isNotNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM password_reset_request WHERE email=?", Integer.class, email))
                .isZero();

        confirmReset(oldToken, "reset-password").andExpect(status().isBadRequest());
        confirmReset(createResetToken(), "reset-password").andExpect(status().isNoContent());
        entityManager.clear();
        assertThat(login("reset-password")).isNotNull();
    }

    private MockHttpSession login(String password) throws Exception {
        return (MockHttpSession) mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(password)))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }

    private String loginBody(String password) {
        return """
                {"email":"%s","password":"%s"}
                """.formatted(email, password);
    }

    private static String changeBody(String email, String currentPassword, String newPassword) {
        return """
                {"email":"%s","currentPassword":"%s","newPassword":"%s"}
                """.formatted(email, currentPassword, newPassword);
    }

    private String createResetToken() {
        String token = (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
        long userId = jdbc.queryForObject("SELECT id FROM app_user WHERE email=?", Long.class, email);
        jdbc.update("INSERT INTO password_reset_token VALUES(?,?,encode(sha256(?::bytea),'hex'),?)",
                email, userId, token, Timestamp.from(Instant.now().plusSeconds(900)));
        return token;
    }

    private ResultActions confirmReset(String token, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/password-reset/confirm").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .with(request -> { request.setRemoteAddr("192.0.2.113"); return request; })
                .content("""
                        {"token":"%s","password":"%s"}
                        """.formatted(token, password)));
    }
}
