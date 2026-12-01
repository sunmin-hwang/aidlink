package io.aidlink.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Authorization fixtures carry the same persistent session version as a real login. */
public final class PostgresTestUsers {
    private PostgresTestUsers() { }
    public static RequestPostProcessor user(JdbcTemplate jdbc, String email, String role) {
        jdbc.update("""
                INSERT INTO app_user(email,password_hash,role,created_at,updated_at)
                VALUES(?,'unused',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) ON CONFLICT(email) DO NOTHING
                """, email, "ROLE_"+role);
        var row=jdbc.queryForMap("SELECT id,credential_version FROM app_user WHERE email=?",email);
        return SecurityMockMvcRequestPostProcessors.user(new VersionedUser(
                ((Number)row.get("id")).longValue(),email,"unused","ROLE_"+role,
                ((Number)row.get("credential_version")).longValue()));
    }
}
