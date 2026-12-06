package io.aidlink.briefing;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.aidlink.briefing.application.BriefingContent;
import io.aidlink.briefing.application.BriefingMailGateway;
import io.aidlink.briefing.application.BriefingPdfRenderer;
import io.aidlink.briefing.application.PersonalBriefingService;
import io.aidlink.interfaces.api.PersonalBriefingController;
import io.aidlink.mail.MailRecipientPolicy;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.authentication.TestingAuthenticationToken;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BriefingPdfFilenameTest {
    private static final String RECIPIENT = "briefing@example.test";

    @Test
    void monthAndWeekUseTheKoreanReportDate() {
        assertThat(reportAt("2026-11-29T14:59:59Z").pdfFilename()).isEqualTo("11월 4주차 정책 브리핑.pdf");
        assertThat(reportAt("2026-11-29T15:00:00Z").pdfFilename()).isEqualTo("12월 1주차 정책 브리핑.pdf");
        assertThat(reportAt("2026-12-06T14:59:59Z").pdfFilename()).isEqualTo("12월 1주차 정책 브리핑.pdf");
        assertThat(reportAt("2026-12-06T15:00:00Z").pdfFilename()).isEqualTo("12월 2주차 정책 브리핑.pdf");
        assertThat(reportAt("2027-01-01T00:00:00Z").pdfFilename()).isEqualTo("12월 5주차 정책 브리핑.pdf");
        assertThat(reportAt("2027-01-03T15:00:00Z").pdfFilename()).isEqualTo("1월 1주차 정책 브리핑.pdf");
    }

    @Test
    void downloadAndEmailKeepTheSameKoreanFilename() throws Exception {
        var report = reportAt("2026-11-30T15:00:00Z");
        var service = mock(PersonalBriefingService.class);
        var renderer = mock(BriefingPdfRenderer.class);
        byte[] pdf = {1, 2, 3};
        when(service.get(RECIPIENT, report.id())).thenReturn(report);
        when(renderer.render(report)).thenReturn(pdf);
        var response = new PersonalBriefingController(service, renderer)
                .pdf(new TestingAuthenticationToken(RECIPIENT, null), report.id());
        String filename = "12월 1주차 정책 브리핑.pdf";
        assertThat(response.getHeaders().getContentDisposition().getFilename()).isEqualTo(filename);
        var mapper = new ObjectMapper().findAndRegisterModules();
        assertThat(mapper.valueToTree(report).path("pdfFilename").asText()).isEqualTo(filename);

        var session = Session.getInstance(new Properties());
        var message = new MimeMessage(session);
        var sender = mock(JavaMailSender.class);
        when(sender.createMimeMessage()).thenReturn(message);
        var gateway = new BriefingMailGateway(sender, true, "noreply@aidlink.test",
                RECIPIENT, new MailRecipientPolicy(false, "aidlink.test"));
        gateway.report(RECIPIENT, report, pdf, UUID.randomUUID());
        verify(sender).send(message);
        var wire = new ByteArrayOutputStream();
        message.writeTo(wire);
        var received = new MimeMessage(session, new ByteArrayInputStream(wire.toByteArray()));
        var parts = (Multipart) received.getContent();
        var attachment = parts.getBodyPart(parts.getCount() - 1);
        assertThat(attachment.getFileName()).isEqualTo(filename);
        assertThat(attachment.getInputStream().readAllBytes()).isEqualTo(pdf);
    }

    private PersonalBriefingService.Report reportAt(String createdAt) {
        var content = new BriefingContent(LocalDate.of(2026, 12, 1), "SEOUL", 0, false, "", List.of());
        return new PersonalBriefingService.Report(UUID.randomUUID(), "COMPLETED", Instant.parse(createdAt), content, null);
    }
}
