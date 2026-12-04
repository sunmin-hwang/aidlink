package io.aidlink.briefing.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.sql.*;
import java.time.*;
import java.util.*;

@Service
@Profile("postgres")
public class WeeklyBriefingService {
    private static final Logger log=LoggerFactory.getLogger(WeeklyBriefingService.class);
    private final JdbcTemplate jdbc;
    private final PersonalBriefingService briefings;
    private final BriefingDeliveryService deliveries;
    private final BriefingMailGateway mail;
    private final Clock clock;
    private final boolean available;
    private final TransactionTemplate transactions;

    public WeeklyBriefingService(JdbcTemplate jdbc,PersonalBriefingService briefings,
            BriefingDeliveryService deliveries,BriefingMailGateway mail,Clock clock,
            PlatformTransactionManager manager,
            @Value("${aidlink.briefing.schedule.enabled:false}") boolean available) {
        this.jdbc=jdbc;this.briefings=briefings;this.deliveries=deliveries;this.mail=mail;
        this.clock=clock;this.available=available;this.transactions=new TransactionTemplate(manager);
    }

    public record Run(String status,Instant scheduledFor,UUID reportId,String deliveryStatus,String message) { }
    public record Settings(boolean configured,boolean available,boolean enabled,int weekday,String time,
                           String timeZone,boolean emailEnabled,Instant nextRunAt,Run lastRun,String mode,boolean trialUsed) { }
    private record User(long id,String email,boolean active,boolean verified) { }
    private record Schedule(boolean enabled,int weekday,LocalTime time,boolean emailEnabled,
                            String consentEmail,Instant nextRunAt,boolean trial) { }

    @Transactional(readOnly=true)
    public Settings get(String email) {
        var user=user(email,false);
        requireAccess(user);
        boolean paid=hasAccess(user.id());
        var row=schedule(user.id());
        var runs=jdbc.query("""
            SELECT r.*,d.status AS delivery_status FROM briefing_schedule_run r
            LEFT JOIN personal_briefing_email_delivery d ON d.id=r.delivery_id
            WHERE r.user_id=? ORDER BY r.scheduled_for DESC LIMIT 1
            """,(rs,n)->new Run(rs.getString("status"),rs.getTimestamp("scheduled_for").toInstant(),
                rs.getObject("report_id",UUID.class),rs.getString("delivery_status"),rs.getString("message")),user.id());
        return new Settings(row!=null,available,row!=null&&row.enabled(),row==null?4:row.weekday(),
            row==null?"09:00":row.time().toString(),"Asia/Seoul",
            row!=null&&row.trial()==(!paid)&&row.emailEnabled()&&user.email().equalsIgnoreCase(row.consentEmail()),
            row==null?null:row.nextRunAt(),runs.isEmpty()?null:runs.getFirst(),paid?"SUBSCRIPTION":"TRIAL",trialUsed(user.id()));
    }

    @Transactional
    public Settings save(String email,boolean enabled,int weekday,LocalTime time,boolean emailEnabled) {
        if(weekday<1||weekday>7||time==null||time.getSecond()!=0||time.getNano()!=0)
            throw error(HttpStatus.BAD_REQUEST,"요일 하나와 30분 단위 시간을 선택해 주세요.");
        var user=user(email,true);
        requireAccess(user);
        boolean trial=!hasAccess(user.id());
        if(enabled&&trial&&trialUsed(user.id()))throw error(HttpStatus.CONFLICT,"무료 체험을 이미 사용했습니다. 기존 보고서를 다시 확인해 주세요.");
        if(enabled&&!available) throw error(HttpStatus.SERVICE_UNAVAILABLE,"지금은 브리핑 일정을 설정할 수 없습니다. 잠시 후 다시 시도해 주세요.");
        if(enabled&&emailEnabled&&(!user.verified()||!mail.available(user.email())))
            throw error(HttpStatus.CONFLICT,"수신 이메일 확인과 발송 가능 상태를 확인해 주세요.");
        var old=schedule(user.id());
        // Keep old minute schedules intact; stopping one must remain possible.
        if(time.getMinute()%30!=0&&(enabled||old==null||!old.time().equals(time)))
            throw error(HttpStatus.BAD_REQUEST,"시간은 30분 단위로 선택해 주세요.");
        if(old!=null&&old.trial()==trial&&old.enabled()==enabled&&old.weekday()==weekday&&old.time().equals(time)
                &&old.emailEnabled()==emailEnabled&&(!emailEnabled||user.email().equalsIgnoreCase(old.consentEmail())))
            return get(email);
        cancelQueued(user.id(),"브리핑 일정 변경으로 발송을 취소했습니다.");
        var now=clock.instant();
        jdbc.update("""
            INSERT INTO briefing_schedule(user_id,enabled,day_of_week,local_time,email_enabled,
                consent_email,consented_at,next_run_at,updated_at,trial) VALUES(?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(user_id) DO UPDATE SET enabled=EXCLUDED.enabled,day_of_week=EXCLUDED.day_of_week,
                local_time=EXCLUDED.local_time,email_enabled=EXCLUDED.email_enabled,
                consent_email=EXCLUDED.consent_email,consented_at=EXCLUDED.consented_at,
                next_run_at=EXCLUDED.next_run_at,updated_at=EXCLUDED.updated_at,trial=EXCLUDED.trial
            """,user.id(),enabled,weekday,Time.valueOf(time),emailEnabled,emailEnabled?user.email():null,
            emailEnabled?ts(now):null,enabled?ts(nextAvailable(user.id(),weekday,time,now)):null,ts(now),trial);
        return get(email);
    }

    /** One transaction per account: report, run and next occurrence commit together. */
    public void processDue() {
        var now=clock.instant();
        var ids=jdbc.queryForList("SELECT user_id FROM briefing_schedule WHERE enabled AND next_run_at<=? ORDER BY next_run_at LIMIT 20",Long.class,ts(now));
        for(long id:ids) {
            try { transactions.executeWithoutResult(status->process(id,now)); }
            catch(RuntimeException exception) {
                // A rollback leaves the same occurrence due, never a half-created report.
                log.warn("Scheduled briefing rolled back: user={} type={}",id,exception.getClass().getSimpleName());
            }
        }
    }

    private void process(long userId,Instant now) {
        var locked=jdbc.query("SELECT id,email,account_status,email_verified_at FROM app_user WHERE id=? FOR UPDATE SKIP LOCKED",this::mapUser,userId);
        if(locked.isEmpty()) return;
        var user=locked.getFirst();
        var schedule=schedule(userId);
        if(schedule==null||!schedule.enabled()||schedule.nextRunAt().isAfter(now)) return;
        var due=WeeklyBriefingTime.latestDue(schedule.weekday(),schedule.time(),schedule.nextRunAt(),now);
        if(due==null) return;
        if(!user.active()||((schedule.trial()&&trialUsed(userId))||(!schedule.trial()&&!hasAccess(userId)))) {
            cancelQueued(userId,"브리핑 이용 상태 변경으로 발송을 취소했습니다.");
            jdbc.update("UPDATE briefing_schedule SET enabled=false,next_run_at=NULL,updated_at=? WHERE user_id=?",ts(now),userId);
            record(userId,due,null,null,"SKIPPED_ACCESS","브리핑 이용 상태를 확인해 주세요.",now);
            return;
        }
        if(alreadyRan(userId,due)) {
            advance(userId,schedule,now);return;
        }
        PersonalBriefingService.Report report;
        try { report=briefings.createForSchedule(user.email(),schedule.trial()); }
        catch(ResponseStatusException exception) {
            if(exception.getStatusCode()!=HttpStatus.CONFLICT) throw exception;
            // Profile validation precedes report writes; trials pause, paid schedules advance.
            record(userId,due,null,null,"SKIPPED_PROFILE",schedule.trial()?"프로필을 저장한 뒤 체험 일정을 다시 설정해 주세요.":"프로필을 저장하면 다음 일정부터 브리핑을 받을 수 있습니다.",now);
            finishOccurrence(userId,schedule,now);return;
        }
        UUID deliveryId=null;
        String message=null;
        if("COMPLETED".equals(report.status())&&schedule.emailEnabled()&&(!schedule.trial()||trialUsed(userId))) {
            if(user.verified()&&user.email().equalsIgnoreCase(schedule.consentEmail())&&mail.available(user.email())) {
                var delivery=deliveries.schedule(user.email(),report.id(),UUID.randomUUID(),null,true);
                deliveryId=delivery.id();
            } else message="이메일 발송 상태가 변경되었습니다. 수신 설정을 확인해 주세요.";
        }
        if(schedule.trial()&&!trialUsed(userId))message="체험 횟수는 유지됩니다. 프로필을 확인한 뒤 일정을 다시 설정해 주세요.";
        record(userId,due,report.id(),deliveryId,"COMPLETED".equals(report.status())?"CREATED":"FAILED",
            "COMPLETED".equals(report.status())?message:(schedule.trial()?"체험 횟수는 유지됩니다. 일정을 다시 설정해 주세요.":"이번 브리핑을 만들지 못했습니다. 다음 일정에 다시 생성합니다."),now);
        finishOccurrence(userId,schedule,now);
    }

    private void finishOccurrence(long id,Schedule schedule,Instant now) {
        if(schedule.trial())jdbc.update("UPDATE briefing_schedule SET enabled=false,next_run_at=NULL,updated_at=? WHERE user_id=?",ts(now),id);
        else advance(id,schedule,now);
    }
    private boolean trialUsed(long id) {return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM briefing_trial WHERE user_id=?)",Boolean.class,id));}
    private void record(long id,Instant due,UUID report,UUID delivery,String status,String message,Instant now) {
        jdbc.update("INSERT INTO briefing_schedule_run(id,user_id,scheduled_for,report_id,delivery_id,status,message,created_at) VALUES(?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING",
            UUID.randomUUID(),id,ts(due),report,delivery,status,message,ts(now));
    }
    private void advance(long id,Schedule schedule,Instant now) {
        jdbc.update("UPDATE briefing_schedule SET next_run_at=?,updated_at=? WHERE user_id=?",
            ts(nextAvailable(id,schedule.weekday(),schedule.time(),now)),ts(now),id);
    }
    private boolean alreadyRan(long id,Instant occurrence) {
        var monday=occurrence.atZone(WeeklyBriefingTime.ZONE).toLocalDate()
            .with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        var start=monday.atStartOfDay(WeeklyBriefingTime.ZONE).toInstant();
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM briefing_schedule_run WHERE user_id=? AND scheduled_for>=? AND scheduled_for<?)",
            Boolean.class,id,ts(start),ts(start.plus(Duration.ofDays(7)))));
    }
    private Instant nextAvailable(long id,int weekday,LocalTime time,Instant after) {
        var next=WeeklyBriefingTime.next(weekday,time,after);
        while(alreadyRan(id,next)) next=WeeklyBriefingTime.next(weekday,time,next);
        return next;
    }
    private void cancelQueued(long id,String message) {
        jdbc.update("""
            UPDATE personal_briefing_email_delivery d SET status='CANCELLED',failure_message=?
            WHERE d.user_id=? AND d.status='SCHEDULED'
            AND EXISTS(SELECT 1 FROM briefing_schedule_run r WHERE r.delivery_id=d.id)
            """,message,id);
    }
    private Schedule schedule(long id) {
        var rows=jdbc.query("SELECT * FROM briefing_schedule WHERE user_id=?",(rs,n)->new Schedule(rs.getBoolean("enabled"),
            rs.getInt("day_of_week"),rs.getTime("local_time").toLocalTime(),rs.getBoolean("email_enabled"),
            rs.getString("consent_email"),rs.getTimestamp("next_run_at")==null?null:rs.getTimestamp("next_run_at").toInstant(),rs.getBoolean("trial")),id);
        return rows.isEmpty()?null:rows.getFirst();
    }
    private User user(String email,boolean lock) {
        var rows=jdbc.query("SELECT id,email,account_status,email_verified_at FROM app_user WHERE lower(email)=lower(?)"+(lock?" FOR UPDATE":""),this::mapUser,email);
        if(rows.isEmpty()) throw error(HttpStatus.UNAUTHORIZED,"로그인이 필요합니다.");
        return rows.getFirst();
    }
    private User mapUser(ResultSet rs,int n) throws SQLException {
        return new User(rs.getLong("id"),rs.getString("email"),"ACTIVE".equals(rs.getString("account_status")),rs.getTimestamp("email_verified_at")!=null);
    }
    private boolean hasAccess(long id) { return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM briefing_test_access WHERE user_id=? AND enabled)",Boolean.class,id)); }
    private void requireAccess(User user) { if(!user.active()) throw error(HttpStatus.FORBIDDEN,"맞춤 브리핑 구독 권한이 필요합니다."); }
    private Timestamp ts(Instant value) { return Timestamp.from(value); }
    private ResponseStatusException error(HttpStatus status,String message) { return new ResponseStatusException(status,message); }
}
