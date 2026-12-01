package io.aidlink.user.application;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.sql.Timestamp;
import java.util.*;

@Service
@Profile("postgres")
public class EmailChangeNoticeWorker {
    private final JdbcTemplate jdbc;
    private final AccountVerificationMailGateway mail;
    private final TransactionTemplate transactions;
    private final Clock clock;
    public EmailChangeNoticeWorker(JdbcTemplate jdbc, AccountVerificationMailGateway mail,
                                    PlatformTransactionManager manager,Clock clock) {
        this.jdbc=jdbc; this.mail=mail; this.transactions=new TransactionTemplate(manager); this.clock=clock;
    }
    @Scheduled(fixedDelayString="${aidlink.account.notice-poll-ms:5000}",
            initialDelayString="${aidlink.account.notice-initial-delay-ms:5000}")
    public void processPending() {
        processPending(null);
    }
    // Also permits a bounded per-account drain without touching other users' queued mail.
    public void processPendingForUser(long userId) { processPending(userId); }
    private void processPending(Long userId) {
        String scope=userId==null?"":" AND user_id=?";
        Object[] staleArgs=userId==null?new Object[]{Timestamp.from(clock.instant().minusSeconds(900))}
                :new Object[]{Timestamp.from(clock.instant().minusSeconds(900)),userId};
        jdbc.update("UPDATE account_email_change_notice SET status='UNKNOWN' WHERE status='SENDING' AND started_at<?"+scope,staleArgs);
        Object[] pendingArgs=userId==null?new Object[]{}:new Object[]{userId};
        for(UUID id:jdbc.queryForList("SELECT id FROM account_email_change_notice WHERE status='QUEUED'"+scope+" ORDER BY created_at LIMIT 20",UUID.class,pendingArgs)) {
            var row=transactions.execute(status->{
                var rows=jdbc.queryForList("SELECT recipient_email,new_email FROM account_email_change_notice WHERE id=? AND status='QUEUED' FOR UPDATE SKIP LOCKED",id);
                if(rows.isEmpty()) return null;
                jdbc.update("UPDATE account_email_change_notice SET status='SENDING',started_at=? WHERE id=?",Timestamp.from(clock.instant()),id);
                return rows.getFirst();
            });
            if(row==null) continue;
            try {
                mail.sendEmailChangedNotice((String)row.get("recipient_email"),(String)row.get("new_email"),id);
                jdbc.update("UPDATE account_email_change_notice SET status='SENT',sent_at=? WHERE id=? AND status='SENDING'",Timestamp.from(clock.instant()),id);
            } catch(ResponseStatusException exception) {
                // The address change is already committed. Never retry uncertain SMTP automatically.
                jdbc.update("UPDATE account_email_change_notice SET status='UNKNOWN' WHERE id=? AND status='SENDING'",id);
            }
        }
    }
}
