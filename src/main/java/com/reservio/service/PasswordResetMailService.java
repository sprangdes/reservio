package com.reservio.service;

import com.reservio.config.AppMailProperties;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;

@Service
public class PasswordResetMailService {
    private static final String BRAND_NAME = "Reservio";
    // Match the customer notification and auth surfaces in frontend/src/styles.css.
    private static final String FONT = "font-family:'Noto Sans TC','PingFang TC','Microsoft JhengHei','Segoe UI',Arial,sans-serif;";
    private static final String CANVAS = "background-color:#faf9f6;";
    private static final String SURFACE = "background-color:#fffefd;";
    private static final String BODY_STYLE = "margin:0;padding:0;" + CANVAS + FONT + "color:#1c2822;";
    private static final String WRAPPER_STYLE = "padding:24px 12px;";
    private static final String CONTAINER_STYLE = "width:100%;max-width:600px;" + SURFACE
            + "border:1px solid #dfdbd3;border-radius:11px;";
    private static final String HEADER_STYLE = "padding:20px 24px 16px;border-bottom:1px solid #dfdbd3;";
    private static final String BRAND_STYLE = "margin:0;color:#004c37;font-family:Georgia,'Times New Roman',serif;font-size:21px;line-height:1.35;font-weight:700;";
    private static final String TITLE_STYLE = "margin:8px 0 0;color:#003d2d;font-size:24px;line-height:1.35;font-weight:800;overflow-wrap:anywhere;";
    private static final String CONTENT_STYLE = "padding:20px 24px 24px;";
    private static final String PARAGRAPH_STYLE = "font-size:16px;line-height:1.7;margin:0 0 16px;color:#1c2822;overflow-wrap:anywhere;";
    private static final String MUTED_STYLE = "font-size:14px;line-height:1.65;margin:0;color:#58665f;";
    private static final String OTP_STYLE = "padding:16px;border:1px solid #d9e4dc;border-radius:7px;background-color:#f4f8f4;color:#003d2d;font-size:32px;line-height:1.25;font-weight:800;letter-spacing:4px;text-align:center;";
    private static final String NOTICE_STYLE = "margin:16px 0;padding:10px 12px;border:1px solid #f0c493;border-radius:7px;background-color:#fffaf3;color:#875a2b;font-size:14px;line-height:1.65;";
    private static final String FOOTER_STYLE = "padding:16px 24px;border-top:1px solid #dfdbd3;color:#58665f;font-size:13px;line-height:1.6;";

    private final JavaMailSender mailSender;
    private final AppMailProperties mailProperties;

    public PasswordResetMailService(JavaMailSender sender, AppMailProperties mailProperties) {
        this.mailSender = sender;
        this.mailProperties = mailProperties;
    }

    public void sendPasswordResetOtp(String recipientEmail, String otp, int expireMinutes) {
        send(recipientEmail, mailProperties.getPasswordResetSubject(),
                buildPlainText(otp, expireMinutes), buildHtml(otp, expireMinutes));
    }

    public void sendEmailVerificationOtp(String recipientEmail, String otp, int expireMinutes) {
        send(recipientEmail, "Reservio Email 驗證碼",
                "您的 Reservio Email 驗證碼是 %s，將於 %d 分鐘後失效。".formatted(otp, expireMinutes),
                buildOtpHtml("Email 驗證碼", "您好，請使用以下驗證碼完成 Reservio Email 驗證。", otp,
                        "此驗證碼將於 %d 分鐘後失效。".formatted(expireMinutes),
                        "若您沒有要求驗證 Email，請忽略此信。"));
    }

    public void sendNotification(String recipientEmail, String subject, String content) {
        send(recipientEmail, subject, content, buildNotificationHtml(subject, content));
    }

    private void send(String recipientEmail, String subject, String plainText, String html) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(
                    message,
                    MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED,
                    StandardCharsets.UTF_8.name()
            );

            helper.setFrom(new InternetAddress(
                    mailProperties.getFrom(),
                    mailProperties.getSenderName(),
                    StandardCharsets.UTF_8.name()
            ));
            helper.setTo(recipientEmail);
            if (mailProperties.getReplyTo() != null && !mailProperties.getReplyTo().isBlank()) {
                helper.setReplyTo(mailProperties.getReplyTo());
            }
            helper.setSubject(subject);
            helper.setText(plainText, html);

            mailSender.send(message);
        } catch (MessagingException | UnsupportedEncodingException e) {
            throw new IllegalStateException("密碼重設信件建立失敗", e);
        }
    }

    private String buildPlainText(String otp, int expireMinutes) {
        return """
                您好，

                您正在重設 Reservio 帳號密碼。

                您的驗證碼是：

                %s

                此驗證碼將於 %d 分鐘後失效。若您沒有要求重設密碼，請忽略此信，您的密碼不會被變更。

                Reservio
                """.formatted(otp, expireMinutes);
    }

    private String buildHtml(String otp, int expireMinutes) {
        return buildOtpHtml("密碼重設驗證碼", "您好，您正在重設 Reservio 帳號密碼。", otp,
                "此驗證碼將於 %d 分鐘後失效。".formatted(expireMinutes),
                "若您沒有要求重設密碼，請忽略此信，您的密碼不會被變更。");
    }

    private String buildOtpHtml(String title, String intro, String otp, String notice, String mutedText) {
        String content = """
                <p class="mail-copy" style="%s">%s</p>
                <p class="mail-copy" style="%s">您的驗證碼是：</p>
                <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" border="0">
                  <tr><td class="mail-code" align="center" style="%s">%s</td></tr>
                </table>
                <p class="mail-notice" style="%s">%s</p>
                <p class="mail-muted" style="%s">%s</p>
                """.formatted(PARAGRAPH_STYLE, HtmlUtils.htmlEscape(intro), PARAGRAPH_STYLE, OTP_STYLE,
                HtmlUtils.htmlEscape(otp), NOTICE_STYLE, HtmlUtils.htmlEscape(notice), MUTED_STYLE,
                HtmlUtils.htmlEscape(mutedText));
        return buildBrandedHtml(title, intro, content);
    }

    private String buildNotificationHtml(String subject, String content) {
        String escapedContent = HtmlUtils.htmlEscape(content)
                .replace("\r\n", "\n")
                .replace("\r", "\n")
                .replace("\n", "<br>");
        String body = """
                <p class="mail-copy" style="%s">%s</p>
                <p class="mail-muted" style="%s">您也可以登入 Reservio 查看最新預約與通知狀態。</p>
                """.formatted(PARAGRAPH_STYLE, escapedContent, MUTED_STYLE);
        return buildBrandedHtml(subject, content, body);
    }

    private String buildBrandedHtml(String title, String preheader, String contentHtml) {
        return """
                <!doctype html>
                <html lang="zh-Hant">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <meta name="color-scheme" content="light dark">
                  <meta name="supported-color-schemes" content="light dark">
                  <style>
                    :root { color-scheme: light dark; supported-color-schemes: light dark; }
                    @media (prefers-color-scheme: dark) {
                      .mail-canvas { background-color:#15251e !important; }
                      .mail-card { background-color:#18251f !important; border-color:#45534c !important; }
                      .mail-header, .mail-footer { border-color:#45534c !important; }
                      .mail-brand, .mail-title { color:#c6e8d4 !important; }
                      .mail-copy { color:#f4f7f2 !important; }
                      .mail-muted, .mail-footer { color:#c6cdc8 !important; }
                      .mail-code { background-color:#23362d !important; border-color:#45534c !important; color:#c6e8d4 !important; }
                      .mail-notice { background-color:#403323 !important; border-color:#875a2b !important; color:#f0c493 !important; }
                    }
                  </style>
                </head>
                <body class="mail-canvas" style="%s">
                  <div style="display:none;mso-hide:all;font-size:1px;line-height:1px;max-height:0;max-width:0;opacity:0;overflow:hidden;">%s</div>
                  <table role="presentation" class="mail-canvas" width="100%%" cellspacing="0" cellpadding="0" border="0" style="%s">
                    <tr>
                      <td align="center" style="%s">
                        <!--[if mso]><table role="presentation" width="600" align="center" cellspacing="0" cellpadding="0" border="0"><tr><td><![endif]-->
                        <table role="presentation" class="mail-card" width="100%%" align="center" cellspacing="0" cellpadding="0" border="0" style="%s">
                          <tr><td class="mail-header" style="%s">
                            <p class="mail-brand" style="%s">%s</p>
                            <h1 class="mail-title" style="%s">%s</h1>
                          </td></tr>
                          <tr><td style="%s">
                            %s
                          </td></tr>
                          <tr><td class="mail-footer" style="%s">這封信由 Reservio 系統自動寄出，請勿直接回覆。</td></tr>
                        </table>
                        <!--[if mso]></td></tr></table><![endif]-->
                      </td>
                    </tr>
                  </table>
                </body>
                </html>
                """.formatted(BODY_STYLE, HtmlUtils.htmlEscape(preheader), CANVAS, WRAPPER_STYLE,
                CONTAINER_STYLE, HEADER_STYLE, BRAND_STYLE, BRAND_NAME, TITLE_STYLE, HtmlUtils.htmlEscape(title),
                CONTENT_STYLE, contentHtml, FOOTER_STYLE);
    }
}
