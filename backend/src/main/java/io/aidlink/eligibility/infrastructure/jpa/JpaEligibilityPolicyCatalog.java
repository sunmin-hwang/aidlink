package io.aidlink.eligibility.infrastructure.jpa;

import io.aidlink.eligibility.application.EligibilityPolicyCatalog;
import io.aidlink.eligibility.application.EligibilityPolicySort;
import io.aidlink.eligibility.application.EligibilityRulePresence;
import io.aidlink.eligibility.domain.RuleNode;
import io.aidlink.policy.application.PageResult;
import io.aidlink.policy.domain.Policy;
import io.aidlink.policy.domain.PolicyLifecycleStatus;
import io.aidlink.policy.infrastructure.jpa.PolicyEntity;
import io.aidlink.policy.infrastructure.jpa.PolicyJpaRepository;
import io.aidlink.policy.infrastructure.jpa.RuleJsonMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Repository
@Profile("postgres")
public class JpaEligibilityPolicyCatalog implements EligibilityPolicyCatalog {
    private final PolicyJpaRepository repository;
    private final RuleJsonMapper ruleJsonMapper;
    private final TransactionTemplate snapshotTransaction;
    private volatile AnalysisRulesSnapshot analysisRules;

    public JpaEligibilityPolicyCatalog(
            PolicyJpaRepository repository,
            RuleJsonMapper ruleJsonMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.repository = repository;
        this.ruleJsonMapper = ruleJsonMapper;
        this.snapshotTransaction = new TransactionTemplate(transactionManager);
        this.snapshotTransaction.setReadOnly(true);
        this.snapshotTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Policy> findWithRules(String category, String regionCode) {
        return repository.findAllWithRuleForEligibility(
                        PolicyLifecycleStatus.ACTIVE,
                        category,
                        regionCode
                ).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public List<Policy> findAnalysisRules(String category, String regionCode) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return findWithRules(category, regionCode);
        }

        String revision = repository.analysisRulesRevision();
        AnalysisRulesSnapshot snapshot = analysisRules;
        if (snapshot == null || !snapshot.revision().equals(revision)) {
            snapshot = refreshAnalysisRules();
        }

        if (category == null && regionCode == null) {
            return snapshot.policies();
        }
        return snapshot.policies().stream()
                .filter(policy -> category == null || category.equals(policy.category()))
                .filter(policy -> regionCode == null || regionCode.equals(policy.regionCode())
                        || "NATIONWIDE".equals(policy.regionCode()))
                .toList();
    }

    private synchronized AnalysisRulesSnapshot refreshAnalysisRules() {
        // Check the revision and load rows from the same database snapshot. Callers wait
        // here without a transaction, leaving connections available to the refresh.
        AnalysisRulesSnapshot refreshed = snapshotTransaction.execute(status -> {
            String revision = repository.analysisRulesRevision();
            AnalysisRulesSnapshot current = analysisRules;
            if (current != null && current.revision().equals(revision)) {
                return current;
            }
            return new AnalysisRulesSnapshot(revision, findWithRules(null, null));
        });
        analysisRules = Objects.requireNonNull(refreshed);
        return analysisRules;
    }

    private record AnalysisRulesSnapshot(String revision, List<Policy> policies) {
    }

    @Override
    @Transactional(readOnly = true)
    public long countWithoutRules(String category, String regionCode) {
        return repository.countWithoutRuleForEligibility(
                PolicyLifecycleStatus.ACTIVE,
                category,
                regionCode
        );
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<Policy> findPage(
            String category,
            String regionCode,
            List<Long> excludedPolicyIds,
            EligibilityRulePresence rulePresence,
            int page,
            int size,
            EligibilityPolicySort sort
    ) {
        boolean excludeDisabled = !excludedPolicyIds.isEmpty();
        Page<Long> ids = repository.findEligibilityPageIds(
                category,
                regionCode,
                rulePresence.name(),
                sort.name(),
                excludeDisabled,
                excludeDisabled ? excludedPolicyIds : List.of(-1L),
                PageRequest.of(page, size)
        );
        int effectivePage = effectivePage(page, ids.getTotalElements(), size);
        if (effectivePage != page) {
            ids = repository.findEligibilityPageIds(
                    category,
                    regionCode,
                    rulePresence.name(),
                    sort.name(),
                    excludeDisabled,
                    excludeDisabled ? excludedPolicyIds : List.of(-1L),
                    PageRequest.of(effectivePage, size)
            );
        }
        return new PageResult<>(
                loadPolicies(ids.getContent()),
                ids.getTotalElements(),
                effectivePage,
                size
        );
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> findCategories() {
        return repository.findDistinctCategories(PolicyLifecycleStatus.ACTIVE);
    }

    private List<Policy> loadPolicies(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, PolicyEntity> entitiesById = new HashMap<>();
        repository.findAllWithRuleByIdIn(ids, PolicyLifecycleStatus.ACTIVE)
                .forEach(entity -> entitiesById.put(entity.getId(), entity));
        return ids.stream()
                .map(entitiesById::get)
                .filter(Objects::nonNull)
                .map(this::toDomain)
                .toList();
    }

    private int effectivePage(int requestedPage, long totalElements, int size) {
        if (totalElements == 0) {
            return 0;
        }
        return Math.toIntExact(Math.min(requestedPage, (totalElements - 1) / size));
    }

    private Policy toDomain(PolicyEntity entity) {
        RuleNode rule = entity.getRule() == null
                ? null
                : ruleJsonMapper.fromJson(entity.getRule().getRuleJson());
        return new Policy(
                entity.getId(),
                entity.getExternalId(),
                entity.getName(),
                entity.getProvider(),
                entity.getCategory(),
                entity.getRegionCode(),
                entity.getDescription(),
                entity.getTargetDescription(),
                entity.getSupportContent(),
                entity.getApplicationStart(),
                entity.getApplicationEnd(),
                entity.getApplicationMethod(),
                entity.getRequiredDocuments(),
                entity.getApplicationUrl(),
                entity.getSourceUrl(),
                entity.getSourceUpdatedAt(),
                entity.getLifecycleStatus(),
                entity.getLastSeenAt(),
                entity.getMissedCollectionCount(),
                entity.getAnalysisStatus(),
                rule
        );
    }
}
