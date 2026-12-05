package io.aidlink.security;

import io.aidlink.control.application.RateLimiter;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;

@Component
public class LoginAttemptLimiter {
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int ATTEMPTS_PER_IP = 120;
    private static final int ATTEMPTS_PER_IP_AND_EMAIL = 8;
    private final RateLimiter rateLimiter;

    public LoginAttemptLimiter(RateLimiter rateLimiter) {
        this.rateLimiter = rateLimiter;
    }

    public boolean tryAcquire(String remoteAddress, String email) {
        String ip = hash(remoteAddress == null ? "unknown" : remoteAddress);
        if (!rateLimiter.tryAcquire("login:ip:" + ip, ATTEMPTS_PER_IP, WINDOW)) {
            return false;
        }
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        return rateLimiter.tryAcquire("login:identity:" + ip + ":" + hash(normalizedEmail),
                ATTEMPTS_PER_IP_AND_EMAIL, WINDOW);
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
