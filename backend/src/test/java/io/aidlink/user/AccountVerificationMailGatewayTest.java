package io.aidlink.user;

import io.aidlink.user.application.AccountVerificationMailGateway;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.server.ResponseStatusException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.util.Properties;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class AccountVerificationMailGatewayTest {
    @Test void disabledAndUnlistedMailIsNotSent() {
        var sender=mock(JavaMailSender.class);
        var disabled=new AccountVerificationMailGateway(sender,false,"from@example.test","owner@example.test",new io.aidlink.mail.MailRecipientPolicy(false,""));
        assertThatThrownBy(()->disabled.send("owner@example.test","code"))
                .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        var restricted=new AccountVerificationMailGateway(sender,true,"from@example.test","owner@example.test",new io.aidlink.mail.MailRecipientPolicy(false,""));
        assertThatThrownBy(()->restricted.send("other@example.test","code")).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(sender);
    }
    @Test void uncertainSmtpFailureDoesNotLeakOrRetryCredentials() {
        var sender=mock(JavaMailSender.class);
        when(sender.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        doThrow(new MailSendException("smtp-password-private")).when(sender).send(any(MimeMessage.class));
        var gateway=new AccountVerificationMailGateway(sender,true,"from@example.test","owner@example.test",new io.aidlink.mail.MailRecipientPolicy(false,""));
        assertThatThrownBy(()->gateway.send("owner@example.test","secret-code"))
                .isInstanceOfSatisfying(ResponseStatusException.class,e->{
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(e.getMessage()).doesNotContain("smtp-password-private","secret-code");
                });
        verify(sender,times(1)).send(any(MimeMessage.class));
    }
    @Test void repeatedNumericCodesDoNotShareIdempotencyKeysAcrossMailRequests() throws Exception {
        var sender=mock(JavaMailSender.class);
        when(sender.createMimeMessage()).thenAnswer(i->new MimeMessage(Session.getInstance(new Properties())));
        var gateway=new AccountVerificationMailGateway(sender,true,"from@example.test","owner@example.test",new io.aidlink.mail.MailRecipientPolicy(false,""));
        gateway.send("owner@example.test","first-token");gateway.send("owner@example.test","first-token");
        gateway.send("owner@example.test","second-token");
        var messages=org.mockito.ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender,times(3)).send(messages.capture());
        var values=messages.getAllValues();
        String first=values.get(0).getHeader("Resend-Idempotency-Key",null);
        assertThat(first).startsWith("signup-verification/").doesNotContain("first-token");
        assertThat(values.get(1).getHeader("Resend-Idempotency-Key",null)).isNotEqualTo(first);
        assertThat(values.get(2).getHeader("Resend-Idempotency-Key",null)).isNotEqualTo(first);
    }
}
