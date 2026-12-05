package io.aidlink.ai.domain;

import io.aidlink.policy.application.PublicPolicyLink;
import io.aidlink.policy.domain.Policy;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record PolicyQualificationText(
        long policyId,
        String policyName,
        String targetDescription,
        String selectionCriteria,
        String exclusionConditions,
        Map<String, String> sources
) {
    public PolicyQualificationText {
        sources = Map.copyOf(sources);
    }

    public PolicyQualificationText(long policyId, String policyName, String targetDescription,
            String selectionCriteria, String exclusionConditions) {
        this(policyId, policyName, targetDescription, selectionCriteria, exclusionConditions, Map.of());
    }

    public static PolicyQualificationText from(Policy policy) {
        Map<String, String> sources = policy.externalId().startsWith("GOV24:")
                ? Map.of(
                        "externalId", policy.externalId(),
                        "datasetUrl", "https://www.data.go.kr/data/15113968/openapi.do",
                        "provider", Objects.toString(policy.provider(), ""),
                        "providerUrl", PublicPolicyLink.usableUrl(policy.sourceUrl()),
                        "textOrigin", "GOV24 serviceList/serviceDetail")
                : Map.of();
        return new PolicyQualificationText(policy.id(), policy.name(), policy.targetDescription(),
                policy.description(), "", sources);
    }

    public Map<String, String> snapshot() {
        if (sources.isEmpty()) return sources;
        var snapshot = new LinkedHashMap<>(sources);
        snapshot.put("policyName", Objects.toString(policyName, ""));
        snapshot.put("targetDescription", Objects.toString(targetDescription, ""));
        snapshot.put("selectionCriteria", Objects.toString(selectionCriteria, ""));
        return snapshot;
    }
}
