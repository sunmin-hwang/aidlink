package io.aidlink.user.application;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

@Service
@Profile("postgres")
public class EmailChangeService {
    public record Caller(long userId, long version, String sessionId) { }
    public record Proof(String proof, Instant expiresAt) { }
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    private final AccountVerificationMailGateway mail;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public EmailChangeService(JdbcTemplate jdbc, PasswordEncoder passwords,
                              AccountVerificationMailGateway mail, Clock clock) {
        this.jdbc=jdbc; this.passwords=passwords; this.mail=mail; this.clock=clock;
    }

    @Transactional(noRollbackFor=ResponseStatusException.class)
    public Proof reauthenticate(Caller caller, String password, String ip) {
        rate("reauth-ip:"+hash(ip),20,false);
        rate("reauth-user:"+caller.userId(),10,false);
        var user=lockedUser(caller);
        if(password==null || password.getBytes(StandardCharsets.UTF_8).length>72
                || !passwords.matches(password,(String)user.get("password_hash")))
            throw error(HttpStatus.BAD_REQUEST,"현재 비밀번호가 올바르지 않습니다.");
        String proof=secret();
        Instant expires=clock.instant().plusSeconds(900);
        jdbc.update("""
                INSERT INTO email_change_challenge(user_id,old_email,credential_version,proof_hash,session_hash,reauth_expires_at)
                VALUES(?,?,?,?,?,?) ON CONFLICT(user_id) DO UPDATE SET old_email=EXCLUDED.old_email,
                credential_version=EXCLUDED.credential_version,proof_hash=EXCLUDED.proof_hash,
                session_hash=EXCLUDED.session_hash,reauth_expires_at=EXCLUDED.reauth_expires_at,
                new_email=NULL,code_hash=NULL,code_expires_at=NULL,attempts=0
                """,caller.userId(),user.get("email"),caller.version(),hash(proof),hash(caller.sessionId()),ts(expires));
        return new Proof(proof,expires);
    }

    @Transactional(noRollbackFor=ResponseStatusException.class)
    public Instant request(Caller caller, String proof, String rawEmail, String ip) {
        rate("request-ip:"+hash(ip),20,false);
        var user=lockedUser(caller);
        var challenge=challenge(caller,proof);
        String email=SignupVerificationService.normalize(rawEmail);
        String old=(String)user.get("email");
        if(old.equalsIgnoreCase(email)) throw error(HttpStatus.BAD_REQUEST,"현재 이메일과 다른 주소를 입력해 주세요.");
        if(exists(email)) throw duplicate();
        mail.requireReady(old);
        mail.requireReady(email);
        rate("request-user:"+caller.userId(),5,true);
        rate("target:"+hash(email),5,true);
        String code=String.format(Locale.ROOT,"%06d",random.nextInt(1_000_000));
        Instant expires=clock.instant().plusSeconds(600);
        Instant proofExpiry=((Timestamp)challenge.get("reauth_expires_at")).toInstant();
        if(proofExpiry.isBefore(expires)) expires=proofExpiry;
        jdbc.update("UPDATE email_change_challenge SET new_email=?,code_hash=?,code_expires_at=?,attempts=0 WHERE user_id=?",
                email,passwords.encode(code),ts(expires),caller.userId());
        try { mail.sendEmailChangeCode(email,code); }
        catch(ResponseStatusException exception) {
            jdbc.update("UPDATE email_change_challenge SET code_hash=NULL,code_expires_at=NULL WHERE user_id=?",caller.userId());
            throw exception; // Keep limits and revoke an uncertain code; no automatic retry.
        }
        return expires;
    }

    @Transactional(noRollbackFor=ResponseStatusException.class)
    public void confirm(Caller caller, String proof, String code, String ip) {
        rate("confirm-ip:"+hash(ip),30,false);
        rate("confirm-user:"+caller.userId(),20,false);
        // Read addresses, acquire the same address locks used by signup/reset, then lock the user.
        var candidates=jdbc.queryForList("SELECT old_email,new_email FROM email_change_challenge WHERE user_id=?",caller.userId());
        if(candidates.isEmpty() || candidates.getFirst().get("new_email")==null) throw invalid();
        String old=(String)candidates.getFirst().get("old_email");
        String email=(String)candidates.getFirst().get("new_email");
        for(String address:java.util.stream.Stream.of(old,email).sorted().toList()) {
            lock("signup:"+address);
        }
        for(String address:java.util.stream.Stream.of(old,email).sorted().toList()) {
            lock("password-reset:"+address);
        }
        var user=lockedUser(caller);
        var challenge=challenge(caller,proof);
        if(!old.equals(user.get("email")) || !email.equals(challenge.get("new_email"))) throw invalid();
        if(challenge.get("code_hash")==null || ((Number)challenge.get("attempts")).intValue()>=5
                || !clock.instant().isBefore(((Timestamp)challenge.get("code_expires_at")).toInstant())) throw invalid();
        jdbc.update("UPDATE email_change_challenge SET attempts=attempts+1 WHERE user_id=?",caller.userId());
        if(code==null || !code.matches("[0-9]{6}") || !passwords.matches(code,(String)challenge.get("code_hash"))) throw invalid();
        if(exists(email)) throw duplicate();
        // A worker that already started sending must finish before its recipient can be changed.
        var active=jdbc.queryForList("SELECT status FROM personal_briefing_email_delivery WHERE user_id=? AND status IN ('SCHEDULED','SENDING') FOR UPDATE",caller.userId());
        var legacyActive=jdbc.queryForList("SELECT d.status FROM policy_briefing_delivery d JOIN policy_subscription s ON s.id=d.subscription_id WHERE s.user_id=? AND d.status IN ('SCHEDULED','SENDING') FOR UPDATE OF d",caller.userId());
        if(java.util.stream.Stream.concat(active.stream(),legacyActive.stream()).anyMatch(row->"SENDING".equals(row.get("status"))))
            throw error(HttpStatus.CONFLICT,"메일을 발송 중입니다. 발송이 끝난 뒤 다시 확인해 주세요.");
        Instant now=clock.instant();
        jdbc.update("UPDATE app_user SET email=?,email_verified_at=?,credential_version=credential_version+1,updated_at=? WHERE id=?",
                email,ts(now),ts(now),caller.userId());
        jdbc.update("DELETE FROM email_change_challenge WHERE user_id=?",caller.userId());
        jdbc.update("DELETE FROM password_reset_token WHERE user_id=?",caller.userId());
        jdbc.update("DELETE FROM password_reset_request WHERE email IN (?,?)",old,email);
        jdbc.update("DELETE FROM signup_email_challenge WHERE email IN (?,?)",old,email);
        jdbc.update("DELETE FROM email_verification_token WHERE user_id=?",caller.userId());
        jdbc.update("UPDATE personal_briefing_email_delivery SET status='CANCELLED',failure_message='이메일 변경으로 이전 수신 주소의 예약을 취소했습니다.' WHERE user_id=? AND status='SCHEDULED'",caller.userId());
        jdbc.update("UPDATE policy_briefing_delivery d SET status='CANCELLED',failure_reason='이메일 변경으로 이전 수신 주소의 예약을 취소했습니다.',updated_at=? FROM policy_subscription s WHERE d.subscription_id=s.id AND s.user_id=? AND d.status='SCHEDULED'",ts(now),caller.userId());
        jdbc.update("INSERT INTO account_email_change_notice(id,user_id,recipient_email,new_email,status,created_at) VALUES(?,?,?,?,'QUEUED',?)",
                UUID.randomUUID(),caller.userId(),old,email,ts(now));
    }

    private Map<String,Object> lockedUser(Caller caller) {
        var rows=jdbc.queryForList("SELECT id,email,password_hash,credential_version FROM app_user WHERE id=? AND account_status='ACTIVE' FOR UPDATE",caller.userId());
        if(rows.isEmpty() || ((Number)rows.getFirst().get("credential_version")).longValue()!=caller.version())
            throw error(HttpStatus.UNAUTHORIZED,"로그인 정보가 만료되었습니다. 다시 로그인해 주세요.");
        return rows.getFirst();
    }
    private Map<String,Object> challenge(Caller caller, String proof) {
        if(proof==null || !proof.matches("[a-f0-9]{64}")) throw invalid();
        var rows=jdbc.queryForList("SELECT * FROM email_change_challenge WHERE user_id=? FOR UPDATE",caller.userId());
        if(rows.isEmpty()) throw invalid();
        var row=rows.getFirst();
        if(!hash(proof).equals(row.get("proof_hash")) || !hash(caller.sessionId()).equals(row.get("session_hash"))
                || ((Number)row.get("credential_version")).longValue()!=caller.version()
                || !clock.instant().isBefore(((Timestamp)row.get("reauth_expires_at")).toInstant())) throw invalid();
        return row;
    }
    private boolean exists(String email) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM app_user WHERE lower(email)=?)",Boolean.class,email));
    }
    private void rate(String bucket,int limit,boolean cooldown) {
        Instant now=clock.instant();
        if(jdbc.update("INSERT INTO email_change_rate VALUES(?,?,?,1) ON CONFLICT DO NOTHING",bucket,ts(now),ts(now))==1) return;
        var row=jdbc.queryForMap("SELECT * FROM email_change_rate WHERE bucket=? FOR UPDATE",bucket);
        Instant start=((Timestamp)row.get("window_start")).toInstant();
        boolean reset=!now.isBefore(start.plusSeconds(3600));
        if((cooldown && now.isBefore(((Timestamp)row.get("last_request_at")).toInstant().plusSeconds(60)))
                || (!reset && ((Number)row.get("requests")).intValue()>=limit))
            throw error(HttpStatus.TOO_MANY_REQUESTS,"요청이 너무 많습니다. 인증 메일 재요청은 1분 뒤, 계속 제한되면 잠시 후 다시 시도해 주세요.");
        jdbc.update("UPDATE email_change_rate SET window_start=?,last_request_at=?,requests=? WHERE bucket=?",
                ts(reset?now:start),ts(now),reset?1:((Number)row.get("requests")).intValue()+1,bucket);
    }
    @Scheduled(fixedDelayString="${aidlink.account.verification-cleanup-ms:3600000}",initialDelay=60000)
    public void cleanupExpired() {
        Instant cutoff=clock.instant().minusSeconds(86400);
        jdbc.update("DELETE FROM email_change_challenge WHERE reauth_expires_at<?",ts(cutoff));
        jdbc.update("DELETE FROM email_change_rate WHERE window_start<?",ts(cutoff));
    }
    private void lock(String key) { jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",key); }
    private String secret() { byte[] bytes=new byte[32]; random.nextBytes(bytes); return HexFormat.of().formatHex(bytes); }
    private static Timestamp ts(Instant value) { return Timestamp.from(value); }
    private static String hash(String value) {
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException exception) {throw new IllegalStateException(exception);}
    }
    private static ResponseStatusException invalid() {return error(HttpStatus.BAD_REQUEST,"인증 정보가 올바르지 않거나 만료되었습니다. 현재 비밀번호를 다시 확인해 주세요.");}
    private static ResponseStatusException duplicate() {return error(HttpStatus.CONFLICT,"사용할 수 없는 이메일입니다. 다른 주소를 입력해 주세요.");}
    private static ResponseStatusException error(HttpStatus status,String message) {return new ResponseStatusException(status,message);}
}
