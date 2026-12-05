package io.aidlink.ai.domain;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

public record PolicyRuleCandidate(
        JsonNode rule,
        List<String> ambiguities,
        String model,
        String responseId,
        long inputTokens,
        long outputTokens,
        Map<String, String> sources,
        boolean manualReview
) {
    public PolicyRuleCandidate {
        rule = rule.deepCopy();
        ambiguities = List.copyOf(ambiguities);
        sources = Map.copyOf(sources);
    }

    public PolicyRuleCandidate(JsonNode rule, List<String> ambiguities, String model,
            String responseId, long inputTokens, long outputTokens) {
        this(rule, ambiguities, model, responseId, inputTokens, outputTokens, Map.of(), false);
    }

    public PolicyRuleCandidate withSources(Map<String, String> evidence) {
        return new PolicyRuleCandidate(rule, ambiguities, model, responseId, inputTokens, outputTokens,
                evidence, manualReview);
    }
}
