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
    public record Selection(List<Policy> policies, Map<Long,List<String>> signals, boolean limited,
                            Map<Long,List<String>> changes) {
        public Selection(List<Policy> policies, Map<Long,List<String>> signals, boolean limited) {
            this(policies, signals, limited, Map.of());
        }
    }
    private final JdbcTemplate jdbc;
    private final PolicyCatalog catalog;
    public WeeklyBriefingCandidates(JdbcTemplate jdbc, PolicyCatalog catalog) { this.jdbc=jdbc;this.catalog=catalog; }

    public Selection load(long userId, String region, Instant now) {
        var since=now.minus(Duration.ofDays(7));
        // Compare consecutive retained source versions, not collection timestamps or generic update dates.
        // Explicit source keys distinguish target/criteria/deadline changes from contact/link edits.
        var rows=jdbc.query("""
            WITH history AS (
              SELECT s.policy_id,s.source,r.collected_at,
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
              WINDOW w AS (PARTITION BY s.policy_id,s.source,s.external_id ORDER BY r.collected_at,r.id)
            ), rule_history AS (
              SELECT policy_id,effective_from,rule_json,
                lag(rule_json) OVER(PARTITION BY policy_id ORDER BY version) AS previous
              FROM policy_rule_version WHERE effective_from<=?
            ), rule_changes AS (
              SELECT DISTINCT ON (policy_id) policy_id,effective_from,previous,rule_json FROM rule_history
              WHERE effective_from>? AND previous IS NOT NULL AND rule_json IS DISTINCT FROM previous
              ORDER BY policy_id,effective_from DESC
            ), events AS (
              SELECT policy_id,bool_or(revision=1 AND collected_at>?) AS fresh,
                bool_or(revision>1 AND collected_at>? AND conditions IS DISTINCT FROM previous) AS changed,
                max(collected_at) AS last_change
              FROM history GROUP BY policy_id
            ), source_changes AS (
              SELECT DISTINCT ON (policy_id,source,field.position) policy_id,source,collected_at,field.position,
                field.label,previous->>field.position AS before,conditions->>field.position AS after
              FROM history CROSS JOIN (VALUES (0,'지원 대상'),(1,'선정 기준'),(2,'신청 기한')) AS field(position,label)
              WHERE revision>1 AND collected_at>? AND conditions->>field.position IS DISTINCT FROM previous->>field.position
              ORDER BY policy_id,source,field.position,revision DESC
            ), source_details AS (
              SELECT policy_id,array_agg(concat(
                to_char(collected_at AT TIME ZONE 'Asia/Seoul','YYYY-MM-DD'),' 수집 원문의 ',label,
                ' · 이전: ',coalesce(nullif(btrim(before),''),'원문에 기재 없음'),
                ' / 변경 후: ',coalesce(nullif(btrim(after),''),'원문에 기재 없음'))
                ORDER BY collected_at DESC,source,position) AS details
              FROM source_changes GROUP BY policy_id
            )
            SELECT p.id,(b.policy_id IS NOT NULL) AS saved,coalesce(e.fresh,false) AS fresh,
              (coalesce(e.changed,false) OR rc.policy_id IS NOT NULL) AS changed,sd.details,
              to_char(rc.effective_from AT TIME ZONE 'Asia/Seoul','YYYY-MM-DD') AS rule_date,
              rc.previous::text AS before_rule,rc.rule_json::text AS after_rule
            FROM policy p LEFT JOIN events e ON e.policy_id=p.id
            LEFT JOIN rule_changes rc ON rc.policy_id=p.id
            LEFT JOIN source_details sd ON sd.policy_id=p.id
            LEFT JOIN policy_bookmark b ON b.policy_id=p.id AND b.user_id=?
            WHERE p.lifecycle_status='ACTIVE' AND (b.policy_id IS NOT NULL OR
              ((CAST(? AS text) IS NULL OR p.region_code IN (?, 'NATIONWIDE')) AND (e.fresh OR e.changed OR rc.policy_id IS NOT NULL)))
            ORDER BY saved DESC,changed DESC,fresh DESC,e.last_change DESC NULLS LAST,p.id LIMIT 301
            """,(rs,n)-> {
                var details = rs.getArray("details");
                return new Signal(rs.getLong("id"),rs.getBoolean("saved"),rs.getBoolean("fresh"),rs.getBoolean("changed"),
                        details == null ? List.of() : Arrays.asList((String[]) details.getArray()),
                        rs.getString("rule_date"),rs.getString("before_rule"),rs.getString("after_rule"));
            },
            region,region,userId,Timestamp.from(now),Timestamp.from(now),Timestamp.from(since),
            Timestamp.from(since),Timestamp.from(since),Timestamp.from(since),userId,region,region);
        var policies=new ArrayList<Policy>();var signals=new LinkedHashMap<Long,List<String>>();
        var changes = new LinkedHashMap<Long,List<String>>();
        for(var row:rows.stream().limit(300).toList()) {
            catalog.findById(row.id()).ifPresent(p->{
                policies.add(p);var labels=new ArrayList<String>();
                if(row.saved())labels.add("저장한 정책");
                if(row.fresh())labels.add("최근 7일 신규 수집");
                if(row.changed())labels.add(BriefingGenerator.CONDITIONS_CHANGED);
                signals.put(p.id(),List.copyOf(labels));
                var details = new ArrayList<>(row.sourceChanges());
                if (row.ruleDate() != null) {
                    details.add(row.ruleDate() + " AIDLINK 자격 판정 기준 업데이트 · 이전: " + ruleSummary(row.beforeRule())
                            + " / 변경 후: " + ruleSummary(row.afterRule()));
                }
                if (!details.isEmpty()) changes.put(p.id(), List.copyOf(details));
            });
        }
        return new Selection(List.copyOf(policies),Map.copyOf(signals),rows.size()>300,Map.copyOf(changes));
    }

    private String ruleSummary(String json) {
        try {
            return ruleSummary(JSON.readTree(json));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return "세부 판정 기준 확인 필요";
        }
    }

    private String ruleSummary(com.fasterxml.jackson.databind.JsonNode node) {
        if (node.path("children").isArray() && !node.path("children").isEmpty()) {
            var children = new ArrayList<String>();
            node.path("children").forEach(child -> children.add(ruleSummary(child)));
            return "(" + String.join(node.path("type").asText().equals("OR") ? " 또는 " : " 그리고 ", children) + ")";
        }
        String description = node.path("description").asText("세부 판정 기준 확인 필요");
        return node.path("field").asText().equals("MANUAL_REVIEW") ? "수동 확인 — " + description : description;
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    private record Signal(long id,boolean saved,boolean fresh,boolean changed,List<String> sourceChanges,
                          String ruleDate,String beforeRule,String afterRule) { }
}
