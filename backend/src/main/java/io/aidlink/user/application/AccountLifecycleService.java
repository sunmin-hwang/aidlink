package io.aidlink.user.application;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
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
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

@Service
@Profile("postgres")
@org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization
public class AccountLifecycleService implements ApplicationRunner {
    public record Recovery(String proof,Instant deletionDueAt) { }
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    private final Clock clock;
    private final AccountErasureLedger ledger;
    private final TransactionTemplate transactions;
    private final SecureRandom random=new SecureRandom();
    private final String dummyHash;
    private volatile boolean ready;
    public AccountLifecycleService(JdbcTemplate jdbc,PasswordEncoder passwords,Clock clock,
                                   AccountErasureLedger ledger,PlatformTransactionManager manager) {
        this.jdbc=jdbc;this.passwords=passwords;this.clock=clock;this.ledger=ledger;
        this.transactions=new TransactionTemplate(manager);this.dummyHash=passwords.encode("unusable-recovery-dummy");
    }
    @Override public void run(ApplicationArguments args) {
        replayErasureLedger();ready=true;processExpired();
    }
    public boolean available() {return ready&&ledger.available();}
    @Transactional(readOnly=true)
    public boolean canRecover(long userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM app_user WHERE id=? AND account_status='WITHDRAWN' AND deletion_due_at>?)",
                Boolean.class,userId,ts(clock.instant())));
    }
    public void replayErasureLedger() {
        for(var entry:ledger.entries()) transactions.executeWithoutResult(status->{
            var rows=jdbc.queryForList("SELECT email,created_at FROM app_user WHERE id=?",entry.userId());
            if(rows.isEmpty() || !((Timestamp)rows.getFirst().get("created_at")).toInstant().equals(Instant.parse(entry.createdAt()))) return;
            lockAddress((String)rows.getFirst().get("email"));
            var locked=jdbc.queryForList("SELECT * FROM app_user WHERE id=? FOR UPDATE",entry.userId());
            if(!locked.isEmpty() && ((Timestamp)locked.getFirst().get("created_at")).toInstant().equals(Instant.parse(entry.createdAt()))) erase(locked.getFirst());
        });
    }

    @Transactional(noRollbackFor=ResponseStatusException.class)
    public Instant withdraw(long userId,long version,String password,boolean acknowledged,String ip) {
        rate("withdraw-ip:"+hash(ip),20);rate("withdraw-user:"+userId,10);
        var user=lockUser(userId);
        if(!"ACTIVE".equals(user.get("account_status")) || ((Number)user.get("credential_version")).longValue()!=version) throw expiredSession();
        if(!acknowledged) throw error(HttpStatus.BAD_REQUEST,"7일 유예와 최종 삭제 안내를 확인해 주세요.");
        if(!matches(password,(String)user.get("password_hash"))) throw error(HttpStatus.BAD_REQUEST,"현재 비밀번호가 올바르지 않습니다.");
        ensureNoSending(userId);
        Instant now=clock.instant(),due=now.plusSeconds(168*3600);
        jdbc.update("UPDATE app_user SET account_status='WITHDRAWN',withdrawal_requested_at=?,deletion_due_at=?,credential_version=credential_version+1,updated_at=? WHERE id=?",ts(now),ts(due),ts(now),userId);
        invalidate(user);
        jdbc.update("UPDATE briefing_schedule SET enabled=false,next_run_at=NULL,updated_at=? WHERE user_id=?",ts(now),userId);
        jdbc.update("UPDATE personal_briefing_email_delivery SET status='CANCELLED',failure_message='회원탈퇴 요청으로 예약을 취소했습니다.' WHERE user_id=? AND status='SCHEDULED'",userId);
        jdbc.update("UPDATE policy_briefing_delivery d SET status='CANCELLED',failure_reason='회원탈퇴 요청으로 예약을 취소했습니다.',updated_at=? FROM policy_subscription s WHERE d.subscription_id=s.id AND s.user_id=? AND d.status='SCHEDULED'",ts(now),userId);
        jdbc.update("DELETE FROM account_email_change_notice WHERE user_id=? AND status='QUEUED'",userId);
        return due;
    }

    @Transactional(noRollbackFor=ResponseStatusException.class)
    public Recovery authenticateRecovery(String rawEmail,String password,String sessionId,String ip) {
        String email=SignupVerificationService.normalize(rawEmail);
        rate("recover-ip:"+hash(ip),20);rate("recover-email:"+hash(email),10);
        lockAddress(email);
        var rows=jdbc.queryForList("SELECT * FROM app_user WHERE lower(email)=? FOR UPDATE",email);
        var user=rows.isEmpty()?null:rows.getFirst();
        boolean correct=matches(password,user==null?dummyHash:(String)user.get("password_hash"));
        if(!correct || user==null || !recoverable(user)) throw invalid();
        byte[] bytes=new byte[32];random.nextBytes(bytes);String proof=HexFormat.of().formatHex(bytes);
        Instant due=((Timestamp)user.get("deletion_due_at")).toInstant();
        Instant expires=clock.instant().plusSeconds(300);if(due.isBefore(expires)) expires=due;
        jdbc.update("INSERT INTO account_recovery_challenge VALUES(?,?,?,?,?) ON CONFLICT(user_id) DO UPDATE SET credential_version=EXCLUDED.credential_version,proof_hash=EXCLUDED.proof_hash,session_hash=EXCLUDED.session_hash,expires_at=EXCLUDED.expires_at",
                user.get("id"),user.get("credential_version"),hash(proof),hash(sessionId),ts(expires));
        return new Recovery(proof,due);
    }
    @Transactional(noRollbackFor=ResponseStatusException.class)
    public void restore(String proof,String sessionId,boolean explicitRestore,String ip) {
        rate("restore-ip:"+hash(ip),20);
        if(!explicitRestore || proof==null || !proof.matches("[a-f0-9]{64}")) throw invalid();
        var rows=jdbc.queryForList("SELECT user_id FROM account_recovery_challenge WHERE proof_hash=?",hash(proof));
        if(rows.isEmpty()) throw invalid();
        long id=((Number)rows.getFirst().get("user_id")).longValue();
        var user=lockUser(id);
        var challenges=jdbc.queryForList("SELECT * FROM account_recovery_challenge WHERE user_id=? FOR UPDATE",id);
        if(challenges.isEmpty() || !recoverable(user)) throw invalid();
        var challenge=challenges.getFirst();
        if(!hash(proof).equals(challenge.get("proof_hash")) || !hash(sessionId).equals(challenge.get("session_hash"))
                || !user.get("credential_version").equals(challenge.get("credential_version"))
                || !clock.instant().isBefore(((Timestamp)challenge.get("expires_at")).toInstant())) throw invalid();
        jdbc.update("UPDATE app_user SET account_status='ACTIVE',withdrawal_requested_at=NULL,deletion_due_at=NULL,credential_version=credential_version+1,updated_at=? WHERE id=?",ts(clock.instant()),id);
        invalidate(user); // Recovery never creates a login session or revives cancelled deliveries.
    }

    /** Called under signup's address lock; expired accounts cannot reserve/recover an old identity. */
    @Transactional
    public void purgeExpiredAddress(String email) {
        lockAddress(email);
        var rows=jdbc.queryForList("SELECT * FROM app_user WHERE lower(email)=? FOR UPDATE",email);
        if(!rows.isEmpty() && expired(rows.getFirst())) finalizeErasure(rows.getFirst());
    }
    public void purgeExpiredForUser(long id) {
        transactions.executeWithoutResult(status->{
            var rows=jdbc.queryForList("SELECT email FROM app_user WHERE id=?",id);
            if(rows.isEmpty()) return;
            purgeExpiredAddress((String)rows.getFirst().get("email"));
        });
    }
    @Scheduled(fixedDelayString="${aidlink.account.erasure-poll-ms:60000}",initialDelay=60000)
    public void processExpired() {
        if(!ready) return;
        for(long id:jdbc.queryForList("SELECT id FROM app_user WHERE account_status='WITHDRAWN' AND deletion_due_at<=? ORDER BY deletion_due_at LIMIT 25",Long.class,ts(clock.instant()))) purgeExpiredForUser(id);
    }
    @Scheduled(fixedDelayString="${aidlink.account.verification-cleanup-ms:3600000}",initialDelay=60000)
    public void cleanupChallenges() {
        Instant cutoff=clock.instant().minusSeconds(86400);
        jdbc.update("DELETE FROM account_recovery_challenge WHERE expires_at<?",ts(cutoff));
        jdbc.update("DELETE FROM account_lifecycle_rate WHERE window_start<?",ts(cutoff));
    }
    private void finalizeErasure(Map<String,Object> user) {
        ledger.record(((Number)user.get("id")).longValue(),((Timestamp)user.get("created_at")).toInstant(),clock.instant());
        erase(user);
    }
    private void erase(Map<String,Object> user) {
        long id=((Number)user.get("id")).longValue();String email=(String)user.get("email");
        // Explicitly delete SET NULL personal snapshots and address-bearing notices before FK cascades.
        jdbc.update("DELETE FROM simulation WHERE user_id=?",id);
        jdbc.update("DELETE FROM account_email_change_notice WHERE user_id=?",id);
        jdbc.update("UPDATE briefing_test_access SET updated_by='삭제된 계정' WHERE updated_by=? AND user_id<>?",email,id);
        invalidate(user);
        for(String table:List.of("signup_email_rate","password_reset_rate","email_change_rate","account_lifecycle_rate"))
            jdbc.update("DELETE FROM "+table+" WHERE bucket IN ('email:'||?,'target:'||?,'recover-email:'||?)",hash(email),hash(email),hash(email));
        for(String prefix:List.of("reauth-user:","request-user:","confirm-user:")) jdbc.update("DELETE FROM email_change_rate WHERE bucket=?",prefix+id);
        jdbc.update("DELETE FROM account_lifecycle_rate WHERE bucket=?","withdraw-user:"+id);
        jdbc.update("DELETE FROM app_user WHERE id=?",id);
    }
    private void invalidate(Map<String,Object> user) {
        Object id=user.get("id"),email=user.get("email");
        jdbc.update("DELETE FROM signup_email_challenge WHERE email=?",email);
        jdbc.update("DELETE FROM password_reset_request WHERE email=?",email);
        jdbc.update("DELETE FROM password_reset_token WHERE user_id=?",id);
        jdbc.update("DELETE FROM email_verification_token WHERE user_id=?",id);
        jdbc.update("DELETE FROM email_change_challenge WHERE user_id=?",id);
        jdbc.update("DELETE FROM account_recovery_challenge WHERE user_id=?",id);
    }
    private Map<String,Object> lockUser(long id) {
        var first=jdbc.queryForList("SELECT email FROM app_user WHERE id=?",String.class,id);
        if(first.isEmpty()) throw invalid();lockAddress(first.getFirst());
        var rows=jdbc.queryForList("SELECT * FROM app_user WHERE id=? FOR UPDATE",id);
        if(rows.isEmpty() || !first.getFirst().equals(rows.getFirst().get("email"))) throw expiredSession();
        return rows.getFirst();
    }
    private void ensureNoSending(long id) {
        var personal=jdbc.queryForList("SELECT status FROM personal_briefing_email_delivery WHERE user_id=? AND status IN ('SCHEDULED','SENDING') FOR UPDATE",id);
        var legacy=jdbc.queryForList("SELECT d.status FROM policy_briefing_delivery d JOIN policy_subscription s ON s.id=d.subscription_id WHERE s.user_id=? AND d.status IN ('SCHEDULED','SENDING') FOR UPDATE OF d",id);
        var notices=jdbc.queryForList("SELECT status FROM account_email_change_notice WHERE user_id=? AND status IN ('QUEUED','SENDING') FOR UPDATE",id);
        if(java.util.stream.Stream.of(personal,legacy,notices).flatMap(List::stream).anyMatch(row->"SENDING".equals(row.get("status"))))
            throw error(HttpStatus.CONFLICT,"메일 발송이 진행 중입니다. 발송이 끝난 뒤 다시 시도해 주세요.");
    }
    private boolean recoverable(Map<String,Object> user) {return "WITHDRAWN".equals(user.get("account_status"))&&clock.instant().isBefore(((Timestamp)user.get("deletion_due_at")).toInstant());}
    private boolean expired(Map<String,Object> user) {return "WITHDRAWN".equals(user.get("account_status"))&&!clock.instant().isBefore(((Timestamp)user.get("deletion_due_at")).toInstant());}
    private boolean matches(String value,String encoded) {return value!=null&&value.getBytes(StandardCharsets.UTF_8).length<=72&&passwords.matches(value,encoded);}
    private void lockAddress(String email) {for(String prefix:List.of("signup:","password-reset:")) jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",prefix+email);}
    private void rate(String bucket,int limit) {
        Instant now=clock.instant();if(jdbc.update("INSERT INTO account_lifecycle_rate VALUES(?,?,1) ON CONFLICT DO NOTHING",bucket,ts(now))==1) return;
        var row=jdbc.queryForMap("SELECT * FROM account_lifecycle_rate WHERE bucket=? FOR UPDATE",bucket);
        boolean reset=!now.isBefore(((Timestamp)row.get("window_start")).toInstant().plusSeconds(3600));
        if(!reset&&((Number)row.get("requests")).intValue()>=limit) throw error(HttpStatus.TOO_MANY_REQUESTS,"요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.");
        jdbc.update("UPDATE account_lifecycle_rate SET window_start=?,requests=? WHERE bucket=?",reset?ts(now):row.get("window_start"),reset?1:((Number)row.get("requests")).intValue()+1,bucket);
    }
    private static Timestamp ts(Instant value){return Timestamp.from(value);}
    private static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static ResponseStatusException invalid(){return error(HttpStatus.BAD_REQUEST,"확인 정보가 올바르지 않거나 복구 기한이 지났습니다.");}
    private static ResponseStatusException expiredSession(){return error(HttpStatus.UNAUTHORIZED,"로그인 정보가 만료되었습니다. 다시 로그인해 주세요.");}
    private static ResponseStatusException error(HttpStatus status,String message){return new ResponseStatusException(status,message);}
}
