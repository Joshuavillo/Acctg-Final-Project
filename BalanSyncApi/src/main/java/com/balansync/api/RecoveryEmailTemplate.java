package com.balansync.api;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mail.javamail.MimeMessageHelper;

/** The original BalanSync email design, packaged with the server for Gmail delivery. */
final class RecoveryEmailTemplate {
    private RecoveryEmailTemplate() {}

    static void apply(MimeMessage message, String code) throws IOException, MessagingException {
        if (code == null || !code.matches("[0-9]{6}"))
            throw new IllegalArgumentException("Verification codes must contain six digits.");
        String html;
        try (var stream = new ClassPathResource("email/verification.html").getInputStream()) {
            html = new String(stream.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("{{CODE}}", code).replace("{{MINUTES}}", "10");
        }
        String text = "Your BalanSync verification code is " + code
                + ". It expires in 10 minutes. If you did not request this, ignore this email.";
        var helper = new MimeMessageHelper(message, MimeMessageHelper.MULTIPART_MODE_RELATED, "UTF-8");
        helper.setText(text, html);
        helper.addInline("balansync-brand", new ClassPathResource("email/balansync-header.png"), "image/png");
    }
}
