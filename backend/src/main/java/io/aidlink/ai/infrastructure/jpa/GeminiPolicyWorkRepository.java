package io.aidlink.ai.infrastructure.jpa;

import io.aidlink.policy.domain.PolicyAnalysisStatus;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

@Repository
@Profile("postgres")
public class GeminiPolicyWorkRepository {
    private final JdbcTemplate jdbc;

    public GeminiPolicyWorkRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<PendingPolicy> findPending(Instant after, int limit) {
        return jdbc.query("""
                SELECT p.id, p.analysis_status
                FROM policy_source ps
                JOIN policy p ON p.id = ps.policy_id
                JOIN LATERAL (
                    SELECT r.collected_at
                    FROM raw_policy r
                    WHERE r.source = ps.source AND r.external_id = ps.external_id
                    ORDER BY r.collected_at DESC, r.id DESC
                    LIMIT 1
                ) revision ON TRUE
                WHERE ps.source = 'GOV24'
                  AND p.lifecycle_status = 'ACTIVE'
                  AND revision.collected_at >= ?
                  AND (
                      (p.analysis_status = 'AI_PARSED' AND (
                          SELECT c.candidate_json ->> 'manualReview'
                          FROM policy_rule_candidate c
                          WHERE c.policy_id = p.id
                          ORDER BY c.created_at DESC, c.id DESC
                          LIMIT 1
                      ) = 'true')
                      OR (p.analysis_status IN ('RAW', 'REVIEW_REQUIRED')
                          AND NOT EXISTS (
                              SELECT FROM policy_rule_candidate c
                              WHERE c.policy_id = p.id AND (
                                  (c.candidate_json ->> 'manualReview' IS DISTINCT FROM 'true' AND c.created_at >= revision.collected_at)
                                  OR (c.candidate_json ->> 'manualReview' = 'true'
                                      AND c.candidate_json #>> '{sources,policyName}' = p.name
                                      AND c.candidate_json #>> '{sources,targetDescription}' = p.target_description
                                      AND c.candidate_json #>> '{sources,selectionCriteria}' = p.description
                                      AND c.candidate_json #>> '{sources,provider}' = p.provider
                                      AND c.candidate_json #>> '{sources,providerUrl}'
                                          = CASE WHEN p.source_link_published_usable
                                              THEN COALESCE(p.verified_source_url, '') ELSE '' END)
                              )
                          )
                          AND NOT EXISTS (
                              SELECT FROM admin_review r
                              WHERE r.policy_id = p.id AND r.reason = 'PARSING_FAILED'
                                AND r.status IN ('OPEN', 'IN_PROGRESS')
                          ))
                  )
                ORDER BY (p.verified_source_url IS NOT NULL AND p.source_link_published_usable) DESC,
                    revision.collected_at, p.id
                LIMIT ?
                """, (row, index) -> new PendingPolicy(
                row.getLong("id"), PolicyAnalysisStatus.valueOf(row.getString("analysis_status"))),
                Timestamp.from(after), limit);
    }

    public record PendingPolicy(long policyId, PolicyAnalysisStatus status) {}
}
