package io.aidlink.mail;

import io.aidlink.briefing.application.BriefingMailGateway;
import io.aidlink.user.application.AccountVerificationMailGateway;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.server.ResponseStatusException;
import java.util.Properties;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class MailRecipientPolicyTest {
    @Test void allowlistDefaultDoesNotOpenWhenListIsEmpty() {
        var policy=new MailRecipientPolicy(false,"");
        assertThat(policy.allows("onboarding@resend.dev","other@example.test",Set.of())).isFalse();
        assertThat(policy.allows("onboarding@resend.dev"," OWNER@example.test ",Set.of("owner@example.test"))).isTrue();
        assertThat(policy.allows("onboarding@resend.dev","other@example.test",Set.of("owner@example.test"))).isFalse();
    }
    @Test void configuredExactSenderDomainAllowsOtherValidRecipients() {
        var policy=new MailRecipientPolicy(true," Notify.Example.test ");
        assertThat(policy.allows("AIDLINK <noreply@notify.example.test>","anyone@other.test",Set.of())).isTrue();
    }
    @Test void publicModeFailsClosedWithoutConfiguredDomain() {
        var policy=new MailRecipientPolicy(true,"");
        assertThat(policy.allows("noreply@example.test","owner@example.test",Set.of("owner@example.test"))).isFalse();
        assertThatThrownBy(()->policy.requireAllowed("noreply@example.test","owner@example.test",Set.of(),"blocked"))
                .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }
    @Test void defaultResendDomainCannotEnablePublicMode() {
        for(String domain:Set.of("resend.dev","sub.resend.dev")) {
            var policy=new MailRecipientPolicy(true,domain);
            assertThat(policy.allows("onboarding@"+domain,"anyone@example.test",Set.of())).isFalse();
        }
    }
    @Test void exactSenderMatchIsRequiredIncludingSubdomains() {
        var policy=new MailRecipientPolicy(true,"notify.example.test");
        for(String from:Set.of("noreply@example.test","noreply@wrong.test","noreply@sub.notify.example.test",""))
            assertThat(policy.allows(from,"owner@example.test",Set.of())).isFalse();
    }
    @Test void malformedMultipleAndHeaderInjectedRecipientsAreRejected() {
        var policy=new MailRecipientPolicy(true,"notify.example.test");
        for(String recipient:Set.of("invalid","a@example.test,b@example.test","Person <a@example.test>","a@example.test\r\nBcc: b@example.test"))
            assertThat(policy.allows("noreply@notify.example.test",recipient,Set.of())).isFalse();
    }
    @Test void accountAndBriefingGatewaysShareThePolicyWithoutIgnoringEnabledFlag() throws Exception {
        var sender=mock(JavaMailSender.class);
        when(sender.createMimeMessage()).thenAnswer(i->new MimeMessage(Session.getInstance(new Properties())));
        var policy=new MailRecipientPolicy(true,"notify.example.test");
        var account=new AccountVerificationMailGateway(sender,true,"noreply@notify.example.test","",policy);
        account.send("new-recipient@other.test","012345");
        var message=org.mockito.ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender).send(message.capture());
        assertThat(message.getValue().getAllRecipients()[0].toString()).isEqualTo("new-recipient@other.test");
        var briefing=new BriefingMailGateway(sender,true,"noreply@notify.example.test","",policy);
        assertThat(briefing.available("new-recipient@other.test")).isTrue();
        briefing.requireReady("new-recipient@other.test");
        assertThat(new BriefingMailGateway(sender,false,"noreply@notify.example.test","",policy).available("new-recipient@other.test")).isFalse();
    }
}
