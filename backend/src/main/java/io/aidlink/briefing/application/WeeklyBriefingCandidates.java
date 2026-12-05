package io.aidlink.briefing.application;

import io.aidlink.policy.application.PolicyCatalog;
import io.aidlink.policy.domain.Policy;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/** Source history is evidence of collection changes, never evidence of eligibility. */
@Component
@Profile("postgres")
public class WeeklyBriefingCandidates {
    public record Selection(List<Policy> policies, Map<Long,List<String>> signals, boolean limited) { }
    private final JdbcTemplate jdbc;
    private final PolicyCatalog catalog;
    public WeeklyBriefingCandidates(JdbcTemplate jdbc, PolicyCatalog catalog) { this.jdbc=jdbc;this.catalog=catalog; }

    public Selection load(long userId, String region, Instant now) {
        var since=now.minus(Duration.ofDays(7));
        // Compare consecutive retained source versions, not collection timestamps or generic update dates.
        // Explicit source keys distinguish target/criteria/deadline changes from contact/link edits.
        var rows=jdbc.query("""
            WITH history AS (
              SELECT s.policy_id,r.collected_at,
                row_number() OVER w AS revision,
                jsonb_build_array(coalesce(r.raw_payload->>'지원대상',r.raw_payload->>'target',''),
                  coalesce(r.raw_payload->>'선정기준',r.raw_payload->>'criteria',''),
                  coalesce(r.raw_payload->>'신청기한',r.raw_payload->>'deadline','')) AS conditions,
                lag(jsonb_build_array(coalesce(r.raw_payload->>'지원대상',r.raw_payload->>'target',''),
                  coalesce(r.raw_payload->>'선정기준',r.raw_payload->>'criteria',''),
                  coalesce(r.raw_payload->>'신청기한',r.raw_payload->>'deadline',''))) OVER w AS previous
              FROM policy_source s JOIN policy p ON p.id=s.policy_id
              JOIN raw_policy r ON r.source=s.source AND r.external_id=s.external_id
              WHERE p.lifecycle_status='ACTIVE' AND (CAST(? AS text) IS NULL OR p.region_code IN (?, 'NATIONWIDE')
                OR EXISTS(SELECT 1 FROM policy_bookmark b WHERE b.policy_id=p.id AND b.user_id=?))
                AND r.collected_at<=?
              WINDOW w AS (PARTITION BY s.policy_id,s.source ORDER BY r.collected_at,r.id)
            ), rule_history AS (
              SELECT policy_id,effective_from,rule_json,
                lag(rule_json) OVER(PARTITION BY policy_id ORDER BY version) AS previous
              FROM policy_rule_version WHERE effective_from<=?
            ), rule_changes AS (
              SELECT DISTINCT policy_id FROM rule_history
              WHERE effective_from>? AND previous IS NOT NULL AND rule_json IS DISTINCT FROM previous
            ), events AS (
              SELECT policy_id,bool_or(revision=1 AND collected_at>?) AS fresh,
                bool_or(revision>1 AND collected_at>? AND conditions IS DISTINCT FROM previous) AS changed,
                max(collected_at) AS last_change
              FROM history GROUP BY policy_id
            )
            SELECT p.id,(b.policy_id IS NOT NULL) AS saved,coalesce(e.fresh,false) AS fresh,
              (coalesce(e.changed,false) OR rc.policy_id IS NOT NULL) AS changed
            FROM policy p LEFT JOIN events e ON e.policy_id=p.id
            LEFT JOIN rule_changes rc ON rc.policy_id=p.id
            LEFT JOIN policy_bookmark b ON b.policy_id=p.id AND b.user_id=?
            WHERE p.lifecycle_status='ACTIVE' AND (b.policy_id IS NOT NULL OR
              ((CAST(? AS text) IS NULL OR p.region_code IN (?, 'NATIONWIDE')) AND (e.fresh OR e.changed OR rc.policy_id IS NOT NULL)))
            ORDER BY saved DESC,changed DESC,fresh DESC,e.last_change DESC NULLS LAST,p.id LIMIT 301
            """,(rs,n)->new Signal(rs.getLong("id"),rs.getBoolean("saved"),rs.getBoolean("fresh"),rs.getBoolean("changed")),
            region,region,userId,Timestamp.from(now),Timestamp.from(now),Timestamp.from(since),
            Timestamp.from(since),Timestamp.from(since),userId,region,region);
        var policies=new ArrayList<Policy>();var signals=new LinkedHashMap<Long,List<String>>();
        for(var row:rows.stream().limit(300).toList()) {
            catalog.findById(row.id()).ifPresent(p->{
                policies.add(p);var labels=new ArrayList<String>();
                if(row.saved())labels.add("저장한 정책");
                if(row.fresh())labels.add("최근 7일 신규 수집");
                if(row.changed())labels.add("최근 7일 대상·신청 조건 변경 감지");
                signals.put(p.id(),List.copyOf(labels));
            });
        }
        return new Selection(List.copyOf(policies),Map.copyOf(signals),rows.size()>300);
    }
    private record Signal(long id,boolean saved,boolean fresh,boolean changed) { }
}
