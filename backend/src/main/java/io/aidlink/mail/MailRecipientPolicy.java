package io.aidlink.mail;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.Set;

/** Recipient routing only: account verification, entitlement and consent remain in their services. */
@Component
public class MailRecipientPolicy {
    private final boolean allowAnyRecipient;
    private final String verifiedSenderDomain;

    public MailRecipientPolicy(
            @Value("${aidlink.mail.allow-any-recipient:false}") boolean allowAnyRecipient,
            @Value("${aidlink.mail.verified-sender-domain:}") String verifiedSenderDomain) {
        this.allowAnyRecipient = allowAnyRecipient;
        this.verifiedSenderDomain = verifiedSenderDomain.trim().toLowerCase(Locale.ROOT);
    }

    public boolean allows(String from, String recipient, Set<String> allowlist) {
        if (!senderReady(from) || !validRecipient(recipient)) return false;
        return allowAnyRecipient || allowlist.contains(recipient.trim().toLowerCase(Locale.ROOT));
    }

    public void requireAllowed(String from, String recipient, Set<String> allowlist, String blockedMessage) {
        if (!senderReady(from)) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "메일 발신 도메인 설정이 준비되지 않았습니다.");
        if (!allows(from, recipient, allowlist))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, blockedMessage);
    }

    private boolean senderReady(String from) {
        String domain = senderDomain(from);
        if (domain == null) return false;
        if (!allowAnyRecipient) return true;
        // This is the operator's verified-domain configuration, not a live DNS/Resend assertion.
        return !verifiedSenderDomain.isBlank()
                && !verifiedSenderDomain.equals("resend.dev")
                && !verifiedSenderDomain.endsWith(".resend.dev")
                && domain.equals(verifiedSenderDomain);
    }

    private static boolean validRecipient(String value) {
        try {
            InternetAddress[] addresses = InternetAddress.parse(value, true);
            if (addresses.length != 1 || addresses[0].isGroup()) return false;
            addresses[0].validate();
            return addresses[0].getAddress().equalsIgnoreCase(value.trim());
        } catch (AddressException | NullPointerException exception) { return false; }
    }

    private static String senderDomain(String from) {
        try {
            InternetAddress[] addresses = InternetAddress.parse(from, true);
            if (addresses.length != 1 || addresses[0].isGroup()) return null;
            addresses[0].validate();
            String address = addresses[0].getAddress();
            int at = address.lastIndexOf('@');
            return at > 0 ? address.substring(at + 1).toLowerCase(Locale.ROOT) : null;
        } catch (AddressException | NullPointerException exception) { return null; }
    }
}
