package io.aidlink.security;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@Profile("postgres")
public class SessionVersionService {
    private final JdbcTemplate jdbc;
    public SessionVersionService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public boolean current(Object principal) {
        if (!(principal instanceof VersionedUser user)) return false;
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM app_user WHERE id=? AND credential_version=? AND account_status='ACTIVE')",
                Boolean.class, user.userId(), user.credentialVersion()));
    }
}
