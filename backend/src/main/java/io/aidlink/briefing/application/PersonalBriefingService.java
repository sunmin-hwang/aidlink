package io.aidlink.briefing.application;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.aidlink.user.application.UserProfileOperations;
import io.aidlink.user.application.UserProfileService;
import io.aidlink.user.infrastructure.jpa.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.temporal.WeekFields;
import java.util.*;

@Service
@Profile("postgres")
@Transactional(readOnly = true)
public class PersonalBriefingService {
    private static final Logger log = LoggerFactory.getLogger(PersonalBriefingService.class);
    private final AppUserJpaRepository users;
    private final UserProfileJpaRepository profiles;
    private final UserProfileOperations profileService;
    private final BriefingGenerator generator;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final WeeklyBriefingCandidates weeklyCandidates;

    public PersonalBriefingService(AppUserJpaRepository users, UserProfileJpaRepository profiles,
                                  UserProfileOperations profileService, BriefingGenerator generator,
                                  JdbcTemplate jdbc, ObjectMapper mapper, WeeklyBriefingCandidates weeklyCandidates) {
        this.users = users; this.profiles = profiles; this.profileService = profileService;
        this.generator = generator; this.jdbc = jdbc; this.mapper = mapper;
        this.weeklyCandidates=weeklyCandidates;
    }

    public record Access(boolean enabled, String source, boolean subscribed, boolean trialUsed) { }
    public record Summary(UUID id, String status, Instant createdAt) { }
    public record Report(UUID id, String status, Instant createdAt, BriefingContent content, String failureMessage) {
        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        public String pdfFilename() {
            var date = createdAt.atZone(WeeklyBriefingTime.ZONE).toLocalDate();
            // Thursday belongs to the month containing at least four days of the week.
            var thursday = date.with(DayOfWeek.THURSDAY);
            int week = thursday.get(WeekFields.ISO.weekOfMonth());
            return String.format(Locale.ROOT, "%d월 %d주차 정책 브리핑.pdf", thursday.getMonthValue(), week);
        }
    }

    public Access access(String email) {
        long id=user(email).getId();boolean paid=enabled(id);
        return new Access(true,paid?"TEST_GRANT":"FREE_TRIAL",paid,trialUsed(id));
    }

    @Transactional
    public Access setAccess(long userId, boolean enabled, String admin) {
        lockUser(userId);
        jdbc.update("""
                INSERT INTO briefing_test_access(user_id, enabled, updated_by, updated_at) VALUES (?, ?, ?, ?)
                ON CONFLICT(user_id) DO UPDATE SET enabled=EXCLUDED.enabled,
                    updated_by=EXCLUDED.updated_by, updated_at=EXCLUDED.updated_at
                """, userId, enabled, admin, java.sql.Timestamp.from(Instant.now()));
        if (!enabled) {
            jdbc.update("UPDATE briefing_schedule SET enabled=false,next_run_at=NULL,updated_at=CURRENT_TIMESTAMP WHERE user_id=?",userId);
            jdbc.update("""
                UPDATE personal_briefing_email_delivery d SET status='CANCELLED',failure_message='브리핑 이용 권한이 변경되었습니다.'
                WHERE d.user_id=? AND d.status='SCHEDULED'
                AND EXISTS(SELECT 1 FROM briefing_schedule_run r WHERE r.delivery_id=d.id)
                """,userId);
        }
        return new Access(enabled, "TEST_GRANT", enabled, trialUsed(userId));
    }

    public List<Summary> list(String email) {
        long userId = user(email).getId();
        return jdbc.query("SELECT id, status, created_at FROM personal_briefing WHERE user_id=? AND (? OR trial) ORDER BY created_at DESC, id LIMIT 20",
                (rs, n) -> new Summary(rs.getObject("id", UUID.class), rs.getString("status"), rs.getTimestamp("created_at").toInstant()), userId, enabled(userId));
    }

    @Transactional(readOnly = true, noRollbackFor = ResponseStatusException.class)
    public Report get(String email, UUID id) {
        long userId=user(email).getId();
        var rows=jdbc.query("SELECT * FROM personal_briefing WHERE id=? AND user_id=?",(rs,n)->new Stored(
            new Report(id,rs.getString("status"),rs.getTimestamp("created_at").toInstant(),readContent(rs.getString("report_payload")),rs.getString("failure_message")),rs.getBoolean("trial")),id,userId);
        if(rows.isEmpty())throw error(HttpStatus.NOT_FOUND,"브리핑을 찾을 수 없습니다.");
        var stored=rows.getFirst();
        if(!enabled(userId)&&!stored.trial())throw error(HttpStatus.FORBIDDEN,"맞춤 브리핑 구독 권한이 필요합니다.");
        return stored.report();
    }
    private record Stored(Report report,boolean trial) { }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public Report create(String email) { return generate(email,null); }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public Report createForSchedule(String email,boolean trial) { return generate(email,trial); }

    private Report generate(String email,Boolean scheduledTrial) {
        var user = user(email);
        lockUser(user.getId()); // Serializes creation with grant/revocation and concurrent generation.
        boolean paid=enabled(user.getId());
        boolean trial=scheduledTrial==null?!paid:scheduledTrial;
        if(!trial&&!paid)throw error(HttpStatus.FORBIDDEN,"맞춤 브리핑 구독 권한이 필요합니다.");
        if(trial&&trialUsed(user.getId()))throw error(HttpStatus.CONFLICT,"무료 체험을 이미 사용했습니다. 기존 보고서를 다시 확인해 주세요.");
        var profile = profileService.get(email);
        if (!profiles.existsById(user.getId()) || profile.equals(UserProfileService.emptyProfile()))
            throw error(HttpStatus.CONFLICT, "프로필을 저장한 뒤 브리핑을 생성해 주세요.");
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        UUID id = UUID.randomUUID();
        BriefingContent content = null;
        String failure = null;
        try { content = generator.generate(profile, now, weeklyCandidates.load(user.getId(),profile.regionCode(),now)); }
        catch (RuntimeException exception) {
            // Persist a failed attempt without exposing profile values or infrastructure details.
            log.warn("Briefing generation failed: report={} type={}", id, exception.getClass().getSimpleName());
            failure = "브리핑을 만들지 못했습니다. 다음 받을 일정을 확인해 주세요.";
        }
        String status = failure == null ? "COMPLETED" : "FAILED";
        jdbc.update("""
                INSERT INTO personal_briefing(id,user_id,status,created_at,profile_snapshot,report_payload,failure_message,trial)
                VALUES (?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb),?,?)
                """, id, user.getId(), status, java.sql.Timestamp.from(now), json(profile),
                content == null ? null : json(content), failure, trial);
        if(trial&&content!=null&&!content.items().isEmpty())
            jdbc.update("INSERT INTO briefing_trial(user_id,consumed_at,report_id) VALUES(?,?,?)",user.getId(),java.sql.Timestamp.from(now),id);
        return new Report(id, status, now, content, failure);
    }

    public boolean trialUsed(long id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM briefing_trial WHERE user_id=?)",Boolean.class,id));
    }
    private boolean enabled(long id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM briefing_test_access WHERE user_id=? AND enabled)", Boolean.class, id));
    }
    private AppUserEntity user(String email) {
        var user=users.findByEmailIgnoreCase(email).orElseThrow(() -> error(HttpStatus.UNAUTHORIZED,"로그인이 필요합니다."));
        if(!user.isActive())throw error(HttpStatus.FORBIDDEN,"이 계정으로는 브리핑을 이용할 수 없습니다.");
        return user;
    }
    private void lockUser(long id) {
        if (jdbc.queryForList("SELECT id FROM app_user WHERE id=? FOR UPDATE", Long.class, id).isEmpty())
            throw error(HttpStatus.NOT_FOUND, "사용자를 찾을 수 없습니다.");
    }
    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (JsonProcessingException exception) { throw new IllegalStateException("브리핑을 저장하지 못했습니다.", exception); }
    }
    private BriefingContent readContent(String value) {
        if (value == null) return null;
        try { return mapper.readValue(value, BriefingContent.class); }
        catch (JsonProcessingException exception) { throw new IllegalStateException("브리핑을 읽지 못했습니다.", exception); }
    }
    private ResponseStatusException error(HttpStatus status, String message) { return new ResponseStatusException(status, message); }
}
