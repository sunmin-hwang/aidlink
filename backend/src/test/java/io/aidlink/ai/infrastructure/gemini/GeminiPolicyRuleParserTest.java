package io.aidlink.ai.infrastructure.gemini;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.aidlink.admin.application.AdminReviewQueue;
import io.aidlink.ai.application.AutomaticRuleValidator;
import io.aidlink.ai.application.PolicyParsingDeferredException;
import io.aidlink.ai.application.PolicyRuleParsingService;
import io.aidlink.ai.domain.PolicyQualificationText;
import io.aidlink.ai.domain.RuleValidationStatus;
import io.aidlink.ai.infrastructure.memory.InMemoryPolicyRuleCandidateStore;
import io.aidlink.collector.application.CanonicalJsonHasher;
import io.aidlink.control.application.OperationLock;
import io.aidlink.observability.AidLinkMetrics;
import io.aidlink.policy.application.PolicyCatalog;
import io.aidlink.policy.domain.Policy;
import io.aidlink.policy.domain.PolicyAnalysisStatus;
import io.aidlink.policy.infrastructure.jpa.RuleJsonMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GeminiPolicyRuleParserTest {
    private static final String MODEL = "gemini-3.5-flash-lite";
    private static final String PATH = "https://gemini.example.test/models/" + MODEL + ":generateContent";
    private final ObjectMapper mapper = new ObjectMapper();
    private final RestClient.Builder builder = RestClient.builder().baseUrl("https://gemini.example.test");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    @Test
    void savesSourceBackedCandidateOnceAndKeepsItInOfficialReview() {
        server.expect(requestTo(PATH))
                .andExpect(jsonPath("$.generationConfig.responseMimeType").value("application/json"))
                .andExpect(jsonPath("$.generationConfig.responseJsonSchema.properties.rule.anyOf").isArray())
                .andExpect(jsonPath("$.generationConfig.maxOutputTokens").value(2048))
                .andRespond(withSuccess(response("STOP"), MediaType.APPLICATION_JSON));
        var parser = new GeminiPolicyRuleParser(builder.build(), mapper, MODEL, 1);
        var policy = policy();
        var catalog = mock(PolicyCatalog.class);
        when(catalog.findById(policy.id())).thenReturn(Optional.of(policy));
        var lock = mock(OperationLock.class);
        when(lock.tryAcquire(anyString(), any())).thenReturn(Optional.of("lock-fixture"));
        var store = new InMemoryPolicyRuleCandidateStore();
        var service = new PolicyRuleParsingService(catalog, parser, store, mapper,
                new CanonicalJsonHasher(mapper), mock(AdminReviewQueue.class), lock, mock(AidLinkMetrics.class));

        var candidate = service.parsePolicy(policy.id());
        assertThat(service.parsePolicy(policy.id())).isEqualTo(candidate);
        assertThat(candidate.sources()).containsEntry("externalId", "GOV24:sample")
                .containsEntry("providerUrl", "https://agency.example.test/program/19")
                .containsEntry("targetDescription", "신청일 기준 만 19세 이상");
        assertThat(candidate.ambiguities()).isEmpty();
        assertThat(candidate.outputTokens()).isEqualTo(82);
        var result = new AutomaticRuleValidator(new RuleJsonMapper(mapper))
                .validate(store.findLatest(policy.id()).orElseThrow(), PolicyQualificationText.from(policy));
        assertThat(result.status()).isEqualTo(RuleValidationStatus.REVIEW_REQUIRED);
        assertThat(result.issues()).extracting(issue -> issue.code())
                .contains("OFFICIAL_REVIEW_REQUIRED")
                .doesNotContain("SOURCE_TEXT_NOT_FOUND");
        var original = PolicyQualificationText.from(policy);
        var changed = new PolicyQualificationText(original.policyId(), original.policyName(),
                "신청일 기준 만 20세 이상", original.selectionCriteria(), original.exclusionConditions(),
                original.sources());
        var changedResult = new AutomaticRuleValidator(new RuleJsonMapper(mapper))
                .validate(store.findLatest(policy.id()).orElseThrow(), changed);
        assertThat(changedResult.issues()).extracting(issue -> issue.code()).contains("SOURCE_SNAPSHOT_CHANGED");
        server.verify();
    }

    @Test
    void dailyAllowanceAndProviderThrottlingDoNotTriggerAnotherRequest() {
        server.expect(requestTo(PATH)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        var parser = new GeminiPolicyRuleParser(builder.build(), mapper, MODEL, 5);
        var evidence = PolicyQualificationText.from(policy());
        assertThatThrownBy(() -> parser.parse(evidence)).isInstanceOf(PolicyParsingDeferredException.class);
        assertThatThrownBy(() -> parser.parse(evidence)).isInstanceOf(PolicyParsingDeferredException.class);
        server.verify();
    }

    @Test
    void incompleteOutputFailsAndTheAttemptStillCountsAgainstTheAllowance() {
        server.expect(requestTo(PATH)).andRespond(withSuccess(response("MAX_TOKENS"), MediaType.APPLICATION_JSON));
        var parser = new GeminiPolicyRuleParser(builder.build(), mapper, MODEL, 1);
        var evidence = PolicyQualificationText.from(policy());
        assertThatThrownBy(() -> parser.parse(evidence)).hasMessageContaining("incomplete");
        assertThatThrownBy(() -> parser.parse(evidence)).isInstanceOf(PolicyParsingDeferredException.class);
        server.verify();
    }

    private String response(String finishReason) {
        var response = mapper.createObjectNode();
        response.put("responseId", "fixture-response");
        var usage = response.putObject("usageMetadata");
        usage.put("promptTokenCount", 100);
        usage.put("candidatesTokenCount", 80);
        usage.put("thoughtsTokenCount", 2);
        var candidate = response.putArray("candidates").addObject();
        candidate.put("finishReason", finishReason);
        candidate.putObject("content").putArray("parts").addObject().put("text", """
                {
                  "rule": {
                    "type": "CONDITION",
                    "field": "AGE",
                    "operator": "GTE",
                    "expectedValues": ["19"],
                    "description": "만 19세 이상",
                    "sourceText": "신청일 기준 만 19세 이상"
                  },
                  "ambiguities": []
                }
                """);
        return response.toString();
    }

    private Policy policy() {
        return new Policy(193, "GOV24:sample", "시범 프로그램", "시범기관", "주거", "SEOUL",
                "정책 목적", "신청일 기준 만 19세 이상", "지원 안내", null, null, "", "",
                "", "https://agency.example.test/program/19", Instant.EPOCH, PolicyAnalysisStatus.RAW, null);
    }
}
