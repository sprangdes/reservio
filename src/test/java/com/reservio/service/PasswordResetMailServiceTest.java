package com.reservio.service;

import com.reservio.config.AppMailProperties;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PasswordResetMailServiceTest {
    private final JavaMailSender sender = mock(JavaMailSender.class);
    private final MimeMessage message = new JavaMailSenderImpl().createMimeMessage();
    private final PasswordResetMailService service = new PasswordResetMailService(sender, new AppMailProperties());

    @BeforeEach
    void prepareMessage() {
        when(sender.createMimeMessage()).thenReturn(message);
    }

    @Test
    void reservationNotificationKeepsPlainTextAndEscapesHtml() throws Exception {
        String title = "預約即將開始";
        String content = "2026-06-29 10:00 剪髮 & 洗髮\r\n示例工作室 <測試>";
        service.sendNotification("guest@example.test", title, content);

        message.saveChanges();
        String html = readPart(message, "text/html");
        writePreview("email-reservation", html);
        verify(sender).send(message);
        assertThat(message.getSubject()).isEqualTo(title);
        assertThat(message.getAllRecipients()).hasSize(1);
        assertThat(message.getAllRecipients()[0].toString()).isEqualTo("guest@example.test");
        assertThat(readPart(message, "text/plain")).isEqualTo(content);
        assertThat(html)
                .contains("<html lang=\"zh-Hant\">", "role=\"presentation\"", "prefers-color-scheme: dark")
                .contains("2026-06-29 10:00 剪髮 &amp; 洗髮<br>示例工作室 &lt;測試&gt;")
                .doesNotContain("<測試>");
    }

    @Test
    void passwordResetKeepsCodeAndExpiryInBothMimeAlternatives() throws Exception {
        service.sendPasswordResetOtp("guest@example.test", "012345", 10);

        message.saveChanges();
        String html = readPart(message, "text/html");
        writePreview("email-password-reset", html);
        verify(sender).send(message);
        assertThat(readPart(message, "text/plain")).contains("012345", "10 分鐘後失效");
        assertThat(html).contains("密碼重設驗證碼", "012345", "10 分鐘後失效", "class=\"mail-code\"");
    }

    @Test
    void emailVerificationKeepsCodeAndExpiryInBothMimeAlternatives() throws Exception {
        service.sendEmailVerificationOtp("guest@example.test", "987654", 5);

        message.saveChanges();
        String html = readPart(message, "text/html");
        writePreview("email-verification", html);
        verify(sender).send(message);
        assertThat(message.getSubject()).isEqualTo("Reservio Email 驗證碼");
        assertThat(readPart(message, "text/plain")).contains("987654", "5 分鐘後失效");
        assertThat(html).contains("Email 驗證碼", "987654", "5 分鐘後失效", "class=\"mail-code\"");
    }

    private String readPart(Part part, String mimeType) throws Exception {
        if (part.isMimeType(mimeType)) {
            return (String) part.getContent();
        }
        if (part.getContent() instanceof Multipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                String match = readPart(multipart.getBodyPart(i), mimeType);
                if (match != null) {
                    return match;
                }
            }
        }
        return null;
    }

    private void writePreview(String name, String html) throws Exception {
        String directory = System.getProperty("reservio.preview.dir");
        if (directory != null) {
            Path path = Files.createDirectories(Path.of(directory)).resolve(name + ".html");
            Files.writeString(path, html);
        }
    }
}
