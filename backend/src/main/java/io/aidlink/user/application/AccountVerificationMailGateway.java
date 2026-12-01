package io.aidlink.user.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import io.aidlink.mail.MailRecipientPolicy;

@Component
@Profile("postgres")
public class AccountVerificationMailGateway {
    private final JavaMailSender sender;
    private final boolean enabled;
    private final String from;
    private final Set<String> recipients;
    private final MailRecipientPolicy recipientPolicy;

    public AccountVerificationMailGateway(JavaMailSender sender,
            @Value("${aidlink.account.mail.enabled:false}") boolean enabled,
            @Value("${aidlink.account.mail.from:}") String from,
            @Value("${aidlink.account.mail.allowed-recipients:}") String allowedRecipients,
            MailRecipientPolicy recipientPolicy) {
        this.sender = sender;
        this.enabled = enabled;
        this.from = from;
        this.recipientPolicy = recipientPolicy;
        this.recipients = Arrays.stream(allowedRecipients.split(","))
                .map(value -> value.trim().toLowerCase(Locale.ROOT))
                .filter(value -> !value.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    public void requireReady(String email) {
        if (!enabled || from.isBlank())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "이메일 인증 발송이 아직 준비되지 않았습니다.");
        recipientPolicy.requireAllowed(from, email, recipients, "현재는 확인된 테스트 수신 주소에서만 가입을 시험할 수 있습니다.");
    }

    public void send(String email, String code) {
        requireReady(email);
        try {
            var helper = new MimeMessageHelper(sender.createMimeMessage(), false, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(email);
            helper.setSubject("[AIDLINK] 회원가입 이메일 인증");
            helper.getMimeMessage().setHeader("Resend-Idempotency-Key", "signup-verification/"
                    + java.util.UUID.randomUUID());
            helper.setText("AIDLINK 회원가입 화면에 아래 6자리 인증번호를 입력해 주세요.\n\n" + code
                    + "\n\n15분 동안 유효하며 한 번만 사용할 수 있습니다. 요청하지 않았다면 무시해 주세요.");
            sender.send(helper.getMimeMessage());
        } catch (jakarta.mail.MessagingException | MailException exception) {
            // Do not expose SMTP credentials or uncertain delivery details to clients/logs.
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "인증 메일의 발송 결과를 확인하지 못했습니다. 1분 뒤 새 코드를 요청해 주세요.");
        }
    }

    public void sendPasswordReset(String email, String link) {
        requireReady(email);
        try {
            var helper = new MimeMessageHelper(sender.createMimeMessage(), false, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(email);
            helper.setSubject("[AIDLINK] 비밀번호 재설정");
            helper.getMimeMessage().setHeader("Resend-Idempotency-Key", "password-reset/" + java.util.UUID.randomUUID());
            helper.setText("아래 링크에서 새 비밀번호를 설정해 주세요. 15분 동안 한 번만 사용할 수 있습니다.\n\n"
                    + link + "\n\n완료하면 기존 로그인 세션이 모두 종료됩니다. 요청하지 않았다면 무시해 주세요.");
            sender.send(helper.getMimeMessage());
        } catch (jakarta.mail.MessagingException | MailException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "재설정 메일의 발송 결과를 확인하지 못했습니다.");
        }
    }

    public void sendEmailChangeCode(String email, String code) {
        sendAccountMessage(email,"[AIDLINK] 이메일 변경 인증",
                "새 이메일을 확인하려면 AIDLINK 이메일 변경 화면에 아래 6자리 인증번호를 입력해 주세요.\n\n"+code
                +"\n\n최대 10분 동안 한 번만 사용할 수 있습니다. 현재 비밀번호 확인 후 15분이 지나면 다시 시작해 주세요. 요청하지 않았다면 무시해 주세요.",
                "email-change/"+java.util.UUID.randomUUID());
    }

    public void sendEmailChangedNotice(String email,String newEmail,java.util.UUID id) {
        sendAccountMessage(email,"[AIDLINK] 로그인 이메일 변경 안내",
                "AIDLINK 계정의 로그인 이메일이 아래 주소로 변경되었습니다.\n\n"+newEmail
                +"\n\n기존 로그인 세션은 모두 종료되었습니다. 본인이 변경하지 않았다면 새 주소로의 접근을 확인하고 계정 보안을 점검해 주세요.",
                "email-change-notice/"+id);
    }

    private void sendAccountMessage(String email,String subject,String text,String key) {
        requireReady(email);
        try {
            var helper=new MimeMessageHelper(sender.createMimeMessage(),false,StandardCharsets.UTF_8.name());
            helper.setFrom(from); helper.setTo(email); helper.setSubject(subject); helper.setText(text);
            helper.getMimeMessage().setHeader("Resend-Idempotency-Key",key);
            sender.send(helper.getMimeMessage());
        } catch(jakarta.mail.MessagingException | MailException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"메일 발송 결과를 확인하지 못했습니다. 잠시 후 다시 시도해 주세요.");
        }
    }
}
