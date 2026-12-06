package io.aidlink.policy.link;

import io.aidlink.policy.application.PublicPolicyCache;
import io.aidlink.policy.application.PublicPolicyLink;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

@Service
@Profile("postgres")
public class PolicyLinkService {
    static final String POLICY_HASH="md5(jsonb_build_array(name,provider,external_id,category,region_code,target_description,support_content,application_method,required_documents,application_period_raw,source_url,application_url)::text)";
    private static final long LOCK_KEY = 418632017;
    private final JdbcTemplate jdbc;
    private final PolicyLinkInspector inspector;
    private final PublicPolicyCache cache;
    private final Gov24BrowserReceipts browserReceipts;

    public PolicyLinkService(JdbcTemplate jdbc, PolicyLinkInspector inspector, PublicPolicyCache cache,
                             Gov24BrowserReceipts browserReceipts) {
        this.jdbc = jdbc;
        this.inspector = inspector;
        this.cache = cache;
        this.browserReceipts = browserReceipts;
    }

    public record LinkView(long policyId, String policyName, String provider, String sourceUrl,
                           String verifiedSourceUrl, Instant verifiedAt, String checkedUrl, String status,
                           Instant checkedAt, String finalUrl, Integer httpStatus, String reason,
                           int failures, Instant nextCheckAt, String reviewedBy, String reviewEvidence) { }
    public record LinkPage(List<LinkView> content, long totalElements, int totalPages, int page, int size) { }

    private static final String PROJECTION = """
            SELECT id, name, provider, source_url, verified_source_url, source_link_verified_at,
                source_link_checked_url, source_link_status, source_link_checked_at,
                source_link_final_url, source_link_http_status, source_link_reason,
                source_link_failures, source_link_next_check_at, source_link_reviewed_by,
                source_link_review_evidence FROM policy
            """;

    public LinkPage list(int page, String status, String query) {
        if (page < 0) throw new IllegalArgumentException("페이지 번호를 확인해 주세요.");
        if (status != null && !status.isBlank()) LinkCheckResult.Status.valueOf(status);
        String filter = " WHERE lifecycle_status = 'ACTIVE' AND (? = '' OR source_link_status = ?)"
                + " AND (? = '' OR name ILIKE ? OR external_id ILIKE ?)";
        String selected = status == null ? "" : status;
        String q = query == null ? "" : query.trim();
        Object[] args = {selected, selected, q, "%" + q + "%", "%" + q + "%"};
        long total = jdbc.queryForObject("SELECT count(*) FROM policy" + filter, Long.class, args);
        int pages = (int) ((total + 19) / 20);
        int effective = Math.min(page, Math.max(0, pages - 1));
        List<LinkView> content = jdbc.query(PROJECTION + filter + " ORDER BY id LIMIT 20 OFFSET " + (effective * 20L),
                (rs, row) -> view(rs), args);
        return new LinkPage(content, total, pages, effective, 20);
    }

    public LinkView get(long id) {
        return jdbc.query(PROJECTION + " WHERE id = ?", (rs, row) -> view(rs), id)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "정책을 찾을 수 없습니다."));
    }

    public LinkView check(long id, String candidateUrl) {
        return locked(() -> inspectAndSave(id, candidateUrl));
    }

    private LinkView inspectAndSave(long id, String candidateUrl) {
        LinkView policy = get(id);
        String hash=policyHash(id);
        String url = candidateUrl == null || candidateUrl.isBlank()
                ? (policy.verifiedSourceUrl() == null ? policy.sourceUrl() : policy.verifiedSourceUrl())
                : candidateUrl.trim();
        if (url.length() > 4000) throw new IllegalArgumentException("주소가 너무 깁니다.");
        Instant now = Instant.now();
        if (PublicPolicyLink.isGovernment24BenefitRoute(url)) {
            var receipt = gov24Receipt(policy, url, now).orElseThrow(() -> new ResponseStatusException(
                    HttpStatus.CONFLICT, "정책 ID·제공기관·본문이 일치하는 최근 정부24 브라우저 관측이 필요합니다."));
            var result = new LinkCheckResult(LinkCheckResult.Status.CONTENT_MATCH, url, 200,
                    "정부24 브라우저 본문 검수 " + receipt.observedAt() + " SHA-256 " + receipt.sha256());
            recordCheck(id, url, result, receipt.observedAt(), hash);
        } else {
            recordCheck(id, url, inspector.inspect(url, policy.policyName()), now, hash);
        }
        cache.evictAll();
        return get(id);
    }

    String policyHash(long id){return jdbc.queryForObject("SELECT "+POLICY_HASH+" FROM policy WHERE id=?",String.class,id);}

    private Optional<Gov24BrowserReceipts.Receipt> gov24Receipt(LinkView policy, String url, Instant now) {
        String externalId = jdbc.queryForObject("SELECT external_id FROM policy WHERE id=?", String.class, policy.policyId());
        return browserReceipts.find(externalId, url, policy.policyName(), policy.provider(), now);
    }

    void recordCheck(long id,String url,LinkCheckResult result,Instant now,String hash) {
        LinkView policy=get(id);
        boolean match = result.status() == LinkCheckResult.Status.CONTENT_MATCH;
        int failures = match ? 0 : url.equals(policy.checkedUrl()) ? policy.failures() + 1 : 1;
        Instant next = now.plus(Duration.ofDays(match ? 7 : Math.min(7, 1L << Math.min(failures - 1, 3))));
        int updated=jdbc.update("""
                UPDATE policy SET source_link_checked_url = ?, source_link_status = ?, source_link_checked_at = ?,
                    source_link_final_url = ?, source_link_http_status = ?, source_link_reason = ?,
                    source_link_failures = ?, source_link_next_check_at = ?,
                    source_link_published_usable = CASE WHEN coalesce(verified_source_url, source_url) = ?
                        THEN ? ELSE source_link_published_usable END,source_link_checked_policy_hash=? WHERE id = ?
                """+" AND lifecycle_status='ACTIVE' AND "+POLICY_HASH+"=?", url, result.status().name(), Timestamp.from(now), result.finalUrl(), result.httpStatus(),
                result.reason(), failures, Timestamp.from(next), url, match,hash,id,hash);
        if(updated!=1)throw new ResponseStatusException(HttpStatus.CONFLICT,"정책 내용이 변경되었습니다. 다시 탐색·점검해 주세요.");
    }

    public LinkView approve(long id, String url, String evidence, String reviewer) {
        var result=locked(() -> approveChecked(id,url,evidence,reviewer));cache.evictAll();return result;
    }

    LinkView approveChecked(long id,String url,String evidence,String reviewer) {
            if (url == null || evidence == null || evidence.trim().length() < 20 || evidence.length() > 4000) {
                throw new IllegalArgumentException("정책명·제공기관·지원 대상·신청 절차를 확인한 근거를 20자 이상 남겨 주세요.");
            }
            if (PublicPolicyLink.isGovernment24BenefitRoute(url.trim())
                    && gov24Receipt(get(id), url.trim(), Instant.now()).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "최근 정부24 브라우저 본문 관측을 찾을 수 없습니다.");
            }
            int changed = jdbc.update("""
                    UPDATE policy SET verified_source_url = source_link_checked_url, source_link_verified_at = ?,
                        source_link_reviewed_by = ?, source_link_review_evidence = ?, source_link_published_usable = TRUE
                    WHERE id = ? AND source_link_checked_url = ? AND source_link_status = 'CONTENT_MATCH'
                        AND source_link_checked_at >= ? AND lifecycle_status='ACTIVE'
                    """+" AND source_link_checked_policy_hash="+POLICY_HASH, Timestamp.from(Instant.now()), reviewer, evidence.trim(), id, url.trim(),
                    Timestamp.from(Instant.now().minus(Duration.ofHours(24))));
            if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "24시간 이내에 본문 일치로 점검한 주소만 등록할 수 있습니다. 먼저 다시 점검해 주세요.");
            return get(id);
    }

    void invalidate(){cache.evictAll();}

    public Map<String, Integer> checkDue(int limit) {
        if (limit < 1 || limit > 50) throw new IllegalArgumentException("한 번에 1~50건만 점검할 수 있습니다.");
        return locked(() -> {
            List<Long> ids = jdbc.queryForList("""
                    SELECT id FROM policy WHERE lifecycle_status = 'ACTIVE'
                        AND nullif(btrim(verified_source_url), '') IS NOT NULL
                        AND (source_link_next_check_at IS NULL OR source_link_next_check_at <= now())
                    ORDER BY (verified_source_url IS NOT NULL) DESC, source_link_next_check_at NULLS FIRST, id LIMIT ?
                    """, Long.class, limit);
            int checked = 0;
            for (long id : ids) {
                LinkView policy = get(id);
                if (PublicPolicyLink.isGovernment24BenefitRoute(policy.verifiedSourceUrl())
                        && gov24Receipt(policy, policy.verifiedSourceUrl(), Instant.now()).isEmpty()) {
                    jdbc.update("UPDATE policy SET source_link_next_check_at = ? WHERE id = ?",
                            Timestamp.from(Instant.now().plus(Duration.ofDays(1))), id);
                    continue;
                }
                inspectAndSave(id, null);
                checked++;
            }
            return Map.of("checked", checked);
        });
    }

    <T> T locked(Supplier<T> action) {
        // Session lock also excludes manual checks/approval on other backend instances.
        return jdbc.execute((ConnectionCallback<T>) connection -> {
            try (var lock = connection.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
                lock.setLong(1, LOCK_KEY);
                try (var result = lock.executeQuery()) {
                    result.next();
                    if (!result.getBoolean(1)) throw new ResponseStatusException(HttpStatus.CONFLICT, "다른 원문 점검이 진행 중입니다. 잠시 후 다시 시도해 주세요.");
                }
            }
            try {
                return action.get();
            } finally {
                try (var unlock = connection.prepareStatement("SELECT pg_advisory_unlock(?)")) {
                    unlock.setLong(1, LOCK_KEY);
                    unlock.execute();
                }
            }
        });
    }

    private static LinkView view(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new LinkView(rs.getLong("id"), rs.getString("name"), rs.getString("provider"),
                rs.getString("source_url"), rs.getString("verified_source_url"), instant(rs, "source_link_verified_at"),
                rs.getString("source_link_checked_url"), rs.getString("source_link_status"), instant(rs, "source_link_checked_at"),
                rs.getString("source_link_final_url"), (Integer) rs.getObject("source_link_http_status"), rs.getString("source_link_reason"),
                rs.getInt("source_link_failures"), instant(rs, "source_link_next_check_at"), rs.getString("source_link_reviewed_by"),
                rs.getString("source_link_review_evidence"));
    }

    private static Instant instant(java.sql.ResultSet rs, String name) throws java.sql.SQLException {
        Timestamp value = rs.getTimestamp(name);
        return value == null ? null : value.toInstant();
    }
}
