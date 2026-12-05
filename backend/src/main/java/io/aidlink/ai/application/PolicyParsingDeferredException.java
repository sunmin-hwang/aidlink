package io.aidlink.ai.application;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class PolicyParsingDeferredException extends ResponseStatusException {
    public PolicyParsingDeferredException(String reason) {
        super(HttpStatus.TOO_MANY_REQUESTS, reason);
    }
}
