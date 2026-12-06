package io.aidlink.policy.link;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.aidlink.policy.application.PublicPolicyLink;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
@Profile("postgres")
class Gov24BrowserReceipts {
    private final Map<String, Receipt> receipts;

    Gov24BrowserReceipts(ObjectMapper mapper, @Value("${AIDLINK_GOV24_BROWSER_RECEIPTS:}") String file) throws IOException {
        receipts = file.isBlank() ? Map.of() : mapper.readValue(Path.of(file).toFile(), new TypeReference<List<Receipt>>() {})
                .stream().collect(Collectors.toUnmodifiableMap(Receipt::externalId, Function.identity()));
    }

    record Receipt(String externalId, String url, String name, String provider, Instant observedAt, String sha256,
                   int httpStatus, String target, String benefit, String procedure, String period) {
        boolean matches(String id, String candidate, String policyName, String agency, Instant now) {
            return id.equals(PublicPolicyLink.government24PolicyId(candidate)) && candidate.equals(url)
                    && policyName.equals(name) && agency.equals(provider) && httpStatus == 200
                    && observedAt != null && !observedAt.isAfter(now) && observedAt.isAfter(now.minus(Duration.ofHours(24)))
                    && sha256 != null && sha256.matches("[0-9a-f]{64}")
                    && present(target) && present(benefit) && present(procedure) && present(period);
        }

        private static boolean present(String value) {
            return value != null && !value.isBlank();
        }
    }

    Optional<Receipt> find(String id, String url, String name, String provider, Instant now) {
        return Optional.ofNullable(receipts.get(id)).filter(r -> r.matches(id, url, name, provider, now));
    }
}
