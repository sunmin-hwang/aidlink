package io.aidlink.ai.infrastructure.gemini;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration
@ConditionalOnProperty(prefix = "aidlink.ai.gemini", name = "enabled", havingValue = "true")
public class GeminiRuleParserConfiguration {
    @Bean
    @Qualifier("geminiRestClient")
    RestClient geminiRestClient(RestClient.Builder builder, @Value("${aidlink.ai.gemini.api-key:}") String key) {
        if (key.isBlank()) {
            throw new IllegalStateException("AIDLINK_GEMINI_API_KEY is required when the Gemini parser is enabled");
        }
        var httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        var requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(30));
        return builder.requestFactory(requestFactory)
                .baseUrl("https://generativelanguage.googleapis.com/v1beta")
                .defaultHeader("x-goog-api-key", key)
                .build();
    }
}
