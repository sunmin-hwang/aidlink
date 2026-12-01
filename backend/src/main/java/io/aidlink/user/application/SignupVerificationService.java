package io.aidlink.user.application;

import io.aidlink.user.infrastructure.jpa.AppUserEntity;
import io.aidlink.user.infrastructure.jpa.AppUserJpaRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;

@Service
@Profile("postgres")
public class SignupVerificationService {
    private final JdbcTemplate jdbc;
    private final AppUserJpaRepository users;
    private final PasswordEncoder passwords;
    private final AccountVerificationMailGateway mail;
    private final Clock clock;
    private final AccountLifecycleService lifecycle;
    private final SecureRandom random = new SecureRandom();

    public SignupVerificationService(JdbcTemplate jdbc, AppUserJpaRepository users,
            PasswordEncoder passwords, AccountVerificationMailGateway mail, Clock clock,AccountLifecycleService lifecycle) {
        this.jdbc = jdbc;
        this.users = users;
        this.passwords = passwords;
        this.mail = mail;
        this.clock = clock;
        this.lifecycle=lifecycle;
    }

    public static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    // Commit rate limits even on rejection or uncertain SMTP outcomes. Never auto-retry SMTP.
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public void request(String rawEmail, String remoteAddress) {
        String email = normalize(rawEmail);
        mail.requireReady(email);
        Instant now = clock.instant();
        rate("ip:" + hash(remoteAddress), now, 10, false);
        rate("email:" + hash(email), now, 5, true);
        lock(email);
        lifecycle.purgeExpiredAddress(email);
        // Existing active/withdrawn addresses receive the same possession challenge, never account state.
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        jdbc.update("""
                INSERT INTO signup_email_challenge(email,code_hash,proof_hash,expires_at,attempts,updated_at)
                VALUES (?,?,NULL,?,0,?) ON CONFLICT(email) DO UPDATE SET code_hash=EXCLUDED.code_hash,
                proof_hash=NULL,expires_at=EXCLUDED.expires_at,attempts=0,updated_at=EXCLUDED.updated_at
                """, email, passwords.encode(code), timestamp(now.plusSeconds(900)), timestamp(now));
        try {
            mail.send(email, code);
        } catch (ResponseStatusException exception) {
            jdbc.update("DELETE FROM signup_email_challenge WHERE email=?", email);
            throw exception;
        }
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public String confirm(String rawEmail, String code) {
        String email = normalize(rawEmail);
        lock(email);
        var rows = jdbc.queryForList("SELECT code_hash,expires_at,attempts FROM signup_email_challenge WHERE email=? FOR UPDATE", email);
        Instant now = clock.instant();
        if (rows.isEmpty()) throw invalid();
        var row = rows.getFirst();
        if (row.get("code_hash") == null || ((Number) row.get("attempts")).intValue() >= 5
                || !now.isBefore(((Timestamp) row.get("expires_at")).toInstant())) throw invalid();
        jdbc.update("UPDATE signup_email_challenge SET attempts=attempts+1 WHERE email=?", email);
        if (code == null || !code.matches("[0-9]{6}") || !passwords.matches(code, (String) row.get("code_hash"))) throw invalid();
        String proof = token();
        jdbc.update("UPDATE signup_email_challenge SET code_hash=NULL,proof_hash=?,expires_at=?,updated_at=? WHERE email=?",
                hash(proof), timestamp(now.plusSeconds(600)), timestamp(now), email);
        return proof;
    }

    @Transactional
    public void register(String rawEmail, String rawPassword, String proof) {
        String email = normalize(rawEmail);
        if (rawPassword.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "비밀번호는 UTF-8 기준 72바이트 이내로 입력해 주세요.");
        if (proof == null || !proof.matches("[a-f0-9]{48}")) throw invalid();
        lock(email);
        Instant now = clock.instant();
        int consumed = jdbc.update("DELETE FROM signup_email_challenge WHERE email=? AND proof_hash=? AND expires_at>?",
                email, hash(proof), timestamp(now));
        if (consumed != 1) throw invalid();
        lifecycle.purgeExpiredAddress(email);
        var existing=jdbc.queryForList("SELECT account_status FROM app_user WHERE lower(email)=?",email);
        if(!existing.isEmpty()) {
            if("WITHDRAWN".equals(existing.getFirst().get("account_status")))
                throw new ResponseStatusException(HttpStatus.CONFLICT,"이메일 확인을 마쳤습니다. 탈퇴 취소 및 복구 화면에서 본인 확인 후 복구해 주세요.");
            throw duplicate();
        }
        var user = new AppUserEntity(email, passwords.encode(rawPassword), "ROLE_USER", now);
        user.markEmailVerified(now);
        users.saveAndFlush(user);
    }

    private void rate(String bucket, Instant now, int limit, boolean cooldown) {
        int inserted = jdbc.update("INSERT INTO signup_email_rate VALUES(?,?,?,1) ON CONFLICT DO NOTHING",
                bucket, timestamp(now), timestamp(now));
        if (inserted == 1) return;
        var row = jdbc.queryForMap("SELECT window_start,last_sent_at,requests FROM signup_email_rate WHERE bucket=? FOR UPDATE", bucket);
        Instant last = ((Timestamp) row.get("last_sent_at")).toInstant();
        Instant start = ((Timestamp) row.get("window_start")).toInstant();
        int count = ((Number) row.get("requests")).intValue();
        if (cooldown && now.isBefore(last.plusSeconds(60))) throw limited();
        if (now.isBefore(start.plusSeconds(3600)) && count >= limit) throw limited();
        boolean reset = !now.isBefore(start.plusSeconds(3600));
        jdbc.update("UPDATE signup_email_rate SET window_start=?,last_sent_at=?,requests=? WHERE bucket=?",
                timestamp(reset ? now : start), timestamp(now), reset ? 1 : count + 1, bucket);
    }

    // Separate autocommit statements avoid taking cleanup locks inside signup transactions.
    // Requests still enforce expiry when cleanup is delayed or the service is stopped.
    @Scheduled(fixedDelayString="${aidlink.account.verification-cleanup-ms:3600000}", initialDelay=60000)
    public void cleanupExpired() {
        Instant cutoff = clock.instant().minusSeconds(86400);
        jdbc.update("DELETE FROM signup_email_challenge WHERE expires_at < ?", timestamp(cutoff));
        jdbc.update("DELETE FROM signup_email_rate WHERE window_start < ?", timestamp(cutoff));
    }

    private void lock(String email) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "signup:" + email);
    }
    private String token() { byte[] bytes = new byte[24]; random.nextBytes(bytes); return HexFormat.of().formatHex(bytes); }
    private static Timestamp timestamp(Instant instant) { return Timestamp.from(instant); }
    private static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
    }
    private static ResponseStatusException invalid() { return new ResponseStatusException(HttpStatus.BAD_REQUEST, "인증 정보가 올바르지 않거나 만료되었습니다. 인증 메일을 다시 요청해 주세요."); }
    private static ResponseStatusException limited() { return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "인증 메일 요청이 너무 많습니다. 잠시 후 다시 시도해 주세요."); }
    private static ResponseStatusException duplicate() { return new ResponseStatusException(HttpStatus.CONFLICT, "이미 가입된 이메일입니다. 로그인해 주세요."); }
}
