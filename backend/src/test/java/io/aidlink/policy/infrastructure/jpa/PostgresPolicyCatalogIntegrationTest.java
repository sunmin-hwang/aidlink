package io.aidlink.policy.infrastructure.jpa;

import io.aidlink.eligibility.application.EligibilityPolicyCatalog;
import io.aidlink.eligibility.domain.ConditionRule;
import io.aidlink.policy.application.PolicyCatalog;
import io.aidlink.policy.domain.Policy;
import io.aidlink.policy.domain.PolicyAnalysisStatus;
import io.aidlink.policy.domain.PolicyLifecycleStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("postgres")
@EnabledIfEnvironmentVariable(named = "AIDLINK_RUN_POSTGRES_TEST", matches = "true")
class PostgresPolicyCatalogIntegrationTest {

    @Autowired
    private PolicyCatalog policyCatalog;

    @Autowired
    private PolicyJpaRepository policyRepository;

    @Autowired
    private EligibilityPolicyCatalog eligibilityPolicyCatalog;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void analysisSharesParsedRulesAndRefreshesCommittedPolicyAndRuleChanges() {
        String externalId = "ANALYSIS-SNAPSHOT-" + UUID.randomUUID();
        String category = "Analysis snapshot";
        var policy = policyRepository.saveAndFlush(new PolicyEntity(
                externalId, "Analysis snapshot policy", "Example", category, "NATIONWIDE",
                "Description", "Target", "Support", null, null, "Apply", "Documents",
                "https://example.org/apply", "https://example.org/source",
                PolicyAnalysisStatus.HUMAN_VERIFIED, Instant.now()));
        long policyId = policy.getId();

        try {
            jdbc.update("""
                    INSERT INTO policy_rule (policy_id, rule_json, status)
                    VALUES (?, CAST(? AS jsonb), 'HUMAN_VERIFIED')
                    """, policyId, """
                    {"type":"CONDITION","field":"AGE","operator":"GTE","expectedValues":["19"],"description":"Adult"}
                    """);
            var first = eligibilityPolicyCatalog.findRulesForEvaluation(null, null);
            assertThat(eligibilityPolicyCatalog.findRulesForEvaluation(null, null)).isSameAs(first);
            assertThat(eligibilityPolicyCatalog.findRulesForEvaluation(category, "SEOUL"))
                    .extracting(Policy::id).containsExactly(policyId);
            assertThat(eligibilityPolicyCatalog.findRulesForEvaluation("Other category", "SEOUL")).isEmpty();

            jdbc.update("""
                    UPDATE policy_rule
                    SET rule_json = jsonb_set(rule_json, '{description}', '"Updated rule"')
                    WHERE policy_id = ?
                    """, policyId);
            var updated = eligibilityPolicyCatalog.findRulesForEvaluation(category, "SEOUL");
            assertThat(updated).singleElement().satisfies(result ->
                    assertThat(((ConditionRule) result.rule()).description()).isEqualTo("Updated rule"));

            jdbc.update("""
                    UPDATE policy SET lifecycle_status = 'ARCHIVED', archived_at = CURRENT_TIMESTAMP
                    WHERE id = ?
                    """, policyId);
            assertThat(eligibilityPolicyCatalog.findRulesForEvaluation(category, "SEOUL")).isEmpty();
        } finally {
            jdbc.update("DELETE FROM policy WHERE id = ?", policyId);
        }
    }

    @Test
    void sampleFixturesAreArchivedAndExcludedFromPublicCatalog() {
        assertThat(policyRepository.findByExternalId("SAMPLE-SEOUL-HOUSING"))
                .isPresent()
                .get()
                .satisfies(policy -> assertThat(policy.getLifecycleStatus())
                        .isEqualTo(PolicyLifecycleStatus.ARCHIVED));
        assertThat(policyCatalog.findById(1L)).isEmpty();
        assertThat(policyCatalog.findAll())
                .noneMatch(policy -> policy.externalId().startsWith("SAMPLE-"));
    }
}
