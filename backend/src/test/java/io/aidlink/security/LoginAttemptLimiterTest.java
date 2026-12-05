package io.aidlink.security;

import io.aidlink.control.infrastructure.memory.InMemoryRateLimiter;
import org.junit.jupiter.api.Test;

import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class LoginAttemptLimiterTest {
    private static final String SHARED_IP = "192.0.2.10";
    private final LoginAttemptLimiter limiter = new LoginAttemptLimiter(new InMemoryRateLimiter());

    @Test
    void concurrentRetriesOfTheSameIdentityAreBoundedBeforePasswordVerification() {
        long admitted = IntStream.range(0, 30).parallel()
                .filter(index -> limiter.tryAcquire(SHARED_IP, "Participant@example.test"))
                .count();

        assertThat(admitted).isEqualTo(8);
        assertThat(limiter.tryAcquire(SHARED_IP, "participant@EXAMPLE.test")).isFalse();
        assertThat(limiter.tryAcquire(SHARED_IP, "next-participant@example.test")).isTrue();
        assertThat(limiter.tryAcquire("192.0.2.20", "participant@example.test")).isTrue();
    }

    @Test
    void differentParticipantsCanSignInFromTheSameNetwork() {
        long admitted = IntStream.range(0, 30).parallel()
                .filter(index -> limiter.tryAcquire(SHARED_IP, "participant-" + index + "@example.test"))
                .count();

        assertThat(admitted).isEqualTo(30);
    }
}
