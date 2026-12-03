package io.aidlink.security;

import org.springframework.security.authentication.DisabledException;

/** Raised only after a successful password check for an account still in its recovery window. */
public final class AccountRecoveryRequiredException extends DisabledException {
    public AccountRecoveryRequiredException() {
        super("Account recovery required");
    }
}
