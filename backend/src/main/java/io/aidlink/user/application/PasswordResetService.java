package io.aidlink.user.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;

@Service
@Profile("postgres")
public class PasswordResetService {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    private final AccountVerificationMailGateway mail;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final String baseUrl;
    private final SecureRandom random = new SecureRandom();

    public PasswordResetService(JdbcTemplate jdbc, PasswordEncoder passwords,
            AccountVerificationMailGateway mail, Clock clock, PlatformTransactionManager manager,
            @Value("${aidlink.account.public-base-url:http://localhost:3000}") String baseUrl) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.mail = mail;
        this.clock = clock;
        this.transactions = new TransactionTemplate(manager);
        URI uri = URI.create(baseUrl);
        boolean local = "http".equals(uri.getScheme())
                && ("localhost".equals(uri.getHost()) || "127.0.0.1".equals(uri.getHost()));
        if ((!"https".equals(uri.getScheme()) && !local) || uri.getHost() == null
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !(uri.getPath().isEmpty() || uri.getPath().equals("/"))) {
            throw new IllegalArgumentException("Account public base URL must be a trusted HTTPS origin (HTTP loopback only)");
        }
        this.baseUrl = baseUrl.replaceAll("/+$", "");
    }

    // Identical queue work for existing/missing accounts; SMTP latency never reaches this response.
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public void request(String rawEmail, String remoteAddress) {
        String email = SignupVerificationService.normalize(rawEmail);
        Instant now = clock.instant();
        if (!rate("request-ip:" + hash(remoteAddress), now, 10, false)) throw limited();
        if (!rate("email:" + hash(email), now, 5, true)) return;
        lock(email);
        jdbc.update("DELETE FROM password_reset_token WHERE email=?", email);
        jdbc.update("""
                INSERT INTO password_reset_request VALUES(?,?) ON CONFLICT(email)
                DO UPDATE SET requested_at=EXCLUDED.requested_at
                """, email, ts(now));
    }

    @Scheduled(fixedDelayString="${aidlink.account.reset-poll-ms:5000}",
            initialDelayString="${aidlink.account.reset-initial-delay-ms:5000}")
    public void processPending() {
        for (String email : jdbc.queryForList(
                "SELECT email FROM password_reset_request ORDER BY requested_at LIMIT 20", String.class)) {
            transactions.executeWithoutResult(status -> deliver(email));
        }
    }

    private void deliver(String email) {
        lock(email);
        var jobs = jdbc.queryForList("DELETE FROM password_reset_request WHERE email=? RETURNING requested_at", email);
        if (jobs.isEmpty()) return;
        Instant now = clock.instant();
        if (!now.isBefore(((Timestamp) jobs.getFirst().get("requested_at")).toInstant().plusSeconds(900))) return;
        var users = jdbc.queryForList("SELECT id FROM app_user WHERE lower(email)=? AND (account_status='ACTIVE' OR deletion_due_at>?) FOR UPDATE", email,ts(now));
        if (users.isEmpty()) return;
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);
        jdbc.update("INSERT INTO password_reset_token VALUES(?,?,?,?)", email,
                users.getFirst().get("id"), hash(token), ts(now.plusSeconds(900)));
        try {
            // Fragment keeps the secret out of HTTP requests, server access logs and Referer headers.
            mail.sendPasswordReset(email, baseUrl + "/auth/reset-password#token=" + token);
        } catch (ResponseStatusException exception) {
            jdbc.update("DELETE FROM password_reset_token WHERE email=?", email);
            // Commit removal and request limits. No automatic retry of uncertain SMTP delivery.
        }
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public void reset(String token, String password, String remoteAddress) {
        Instant now = clock.instant();
        if (!rate("submit-ip:" + hash(remoteAddress), now, 20, false)) throw limited();
        validateNewPassword(password);
        if (token == null || !token.matches("[a-f0-9]{64}")) throw invalid();
        String tokenHash = hash(token);
        var emails = jdbc.queryForList("SELECT email FROM password_reset_token WHERE token_hash=?", String.class, tokenHash);
        if (emails.isEmpty()) throw invalid();
        String email = emails.getFirst();
        lock(email);
        // Same lock order as delivery. Re-read token after the lock to reject resend/concurrent consumption.
        var users = jdbc.queryForList("SELECT id FROM app_user WHERE lower(email)=? AND (account_status='ACTIVE' OR deletion_due_at>?) FOR UPDATE", email,ts(clock.instant()));
        if (users.isEmpty()) throw invalid();
        long id = ((Number) users.getFirst().get("id")).longValue();
        var valid = jdbc.queryForList("SELECT user_id FROM password_reset_token WHERE email=? AND token_hash=? AND expires_at>?",
                email, tokenHash, ts(clock.instant()));
        if (valid.isEmpty() || ((Number) valid.getFirst().get("user_id")).longValue() != id) throw invalid();
        // No account lifecycle transition: withdrawal/recovery must remain a separate explicit operation.
        storePassword(id, email, password);
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public void change(long userId, long credentialVersion, String rawEmail, String currentPassword,
            String newPassword, String remoteAddress) {
        validateNewPassword(newPassword);
        Instant now = clock.instant();
        if (!rate("change-user:" + userId, now, 10, false)
                || !rate("change-ip:" + hash(remoteAddress), now, 60, false)) throw limited();

        String email = SignupVerificationService.normalize(rawEmail);
        // Use the same lock order as recovery and email changes.
        lock(email);
        var users = jdbc.queryForList("""
                SELECT email,password_hash,credential_version FROM app_user
                WHERE id=? AND account_status='ACTIVE' FOR UPDATE
                """, userId);
        if (users.isEmpty() || ((Number) users.getFirst().get("credential_version")).longValue() != credentialVersion) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "로그인 정보가 만료되었습니다. 다시 로그인해 주세요.");
        }
        var user = users.getFirst();
        if (!email.equals(SignupVerificationService.normalize((String) user.get("email")))
                || currentPassword == null || currentPassword.getBytes(StandardCharsets.UTF_8).length > 72
                || !passwords.matches(currentPassword, (String) user.get("password_hash"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "가입 이메일과 현재 비밀번호를 확인해 주세요.");
        }

        storePassword(userId, email, newPassword);
        jdbc.update("DELETE FROM email_change_challenge WHERE user_id=?", userId);
    }

    private static void validateNewPassword(String password) {
        if (password == null || password.length() < 8 || password.isBlank()
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "비밀번호는 8자 이상, UTF-8 기준 72바이트 이내로 입력해 주세요.");
        }
    }

    private void storePassword(long id, String email, String password) {
        jdbc.update("UPDATE app_user SET password_hash=?,credential_version=credential_version+1,updated_at=? WHERE id=?",
                passwords.encode(password), ts(clock.instant()), id);
        jdbc.update("DELETE FROM password_reset_token WHERE user_id=?", id);
        jdbc.update("DELETE FROM password_reset_request WHERE email=?", email);
        jdbc.update("DELETE FROM signup_email_challenge WHERE email=?", email);
        jdbc.update("DELETE FROM email_verification_token WHERE user_id=?", id);
    }

    private boolean rate(String bucket, Instant now, int limit, boolean cooldown) {
        int inserted = jdbc.update("INSERT INTO password_reset_rate VALUES(?,?,?,1) ON CONFLICT DO NOTHING",
                bucket, ts(now), ts(now));
        if (inserted == 1) return true;
        var row = jdbc.queryForMap("SELECT * FROM password_reset_rate WHERE bucket=? FOR UPDATE", bucket);
        Instant start = ((Timestamp) row.get("window_start")).toInstant();
        Instant last = ((Timestamp) row.get("last_request_at")).toInstant();
        boolean reset = !now.isBefore(start.plusSeconds(3600));
        if ((cooldown && now.isBefore(last.plusSeconds(60)))
                || (!reset && ((Number) row.get("requests")).intValue() >= limit)) return false;
        jdbc.update("UPDATE password_reset_rate SET window_start=?,last_request_at=?,requests=? WHERE bucket=?",
                ts(reset ? now : start), ts(now), reset ? 1 : ((Number) row.get("requests")).intValue()+1, bucket);
        return true;
    }

    @Scheduled(fixedDelayString="${aidlink.account.verification-cleanup-ms:3600000}", initialDelay=60000)
    public void cleanupExpired() {
        Instant cutoff = clock.instant().minusSeconds(86400);
        jdbc.update("DELETE FROM password_reset_token WHERE expires_at<?", ts(cutoff));
        jdbc.update("DELETE FROM password_reset_request WHERE requested_at<?", ts(cutoff));
        jdbc.update("DELETE FROM password_reset_rate WHERE window_start<?", ts(cutoff));
    }

    private void lock(String email) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?,0))", "password-reset:" + email);
    }
    private static Timestamp ts(Instant time) { return Timestamp.from(time); }
    private static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
    }
    private static ResponseStatusException invalid() { return new ResponseStatusException(HttpStatus.BAD_REQUEST,
            "재설정 링크가 올바르지 않거나 만료되었습니다. 새 링크를 요청해 주세요."); }
    private static ResponseStatusException limited() { return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
            "요청이 너무 많습니다. 잠시 후 다시 시도해 주세요."); }
}
