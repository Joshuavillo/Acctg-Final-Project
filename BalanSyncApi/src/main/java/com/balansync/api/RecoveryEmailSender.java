package com.balansync.api;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** Server-side recovery delivery. Credentials never go to desktop/mobile clients. */
@Service
class RecoveryEmailSender {
    private static final Logger LOG = LoggerFactory.getLogger(RecoveryEmailSender.class);
    private final JavaMailSender smtp;
    private final RestClient resend;
    private final String provider;
    private final String apiKey;
    private final String from;
    private final GmailEmailSender gmail;

    @Autowired
    RecoveryEmailSender(JavaMailSender smtp, RestClient.Builder builder, GmailEmailSender gmail,
            @Value("${balansync.mail.provider}") String provider,
            @Value("${balansync.mail.resend-api-key}") String apiKey,
            @Value("${balansync.mail.from}") String from) {
        this(smtp, deliveryClient(builder), provider, apiKey, from, gmail);
    }

    RecoveryEmailSender(JavaMailSender smtp, RestClient resend, String provider, String apiKey, String from) {
        this(smtp, resend, provider, apiKey, from, null);
    }

    RecoveryEmailSender(JavaMailSender smtp, RestClient resend, String provider, String apiKey, String from,
            GmailEmailSender gmail) {
        this.smtp = smtp;
        this.resend = resend;
        this.provider = provider.trim().toLowerCase(Locale.ROOT);
        this.apiKey = apiKey.trim();
        this.from = from.trim();
        this.gmail = gmail;
    }

    static RestClient deliveryClient(RestClient.Builder builder) {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(10));
        return builder.requestFactory(factory).build();
    }

    void requireConfigured() {
        if (provider.equals("gmail") && gmail != null) {
            gmail.requireConfigured();
            return;
        }
        if (from.isBlank() || !(provider.equals("smtp") || provider.equals("resend"))
                || (provider.equals("resend") && apiKey.isBlank())) {
            throw new ApiErrors.Failure(503,
                    "Email recovery is not configured. Contact the app administrator.");
        }
    }

    void send(String recipient, String code) {
        requireConfigured();
        String subject = "BalanSync password reset";
        String text = "Your BalanSync verification code is " + code
                + ". It expires in 10 minutes. If you did not request this, ignore this email.";
        if (provider.equals("gmail")) {
            gmail.send(recipient, subject, text);
            return;
        }
        try {
            if (provider.equals("resend")) {
                // Do not retry: a timed-out request may already have delivered the email.
                var response = resend.post().uri("https://api.resend.com/emails")
                        .headers(headers -> headers.setBearerAuth(apiKey))
                        .header("User-Agent", "BalanSync/1.0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("from", from, "to", List.of(recipient), "subject", subject, "text", text))
                        .retrieve().toBodilessEntity();
                if (!response.getStatusCode().is2xxSuccessful()) {
                    LOG.warn("Recovery email rejected by Resend (HTTP {}).", response.getStatusCode().value());
                    throw deliveryFailure();
                }
            } else {
                var message = new SimpleMailMessage();
                message.setFrom(from);
                message.setTo(recipient);
                message.setSubject(subject);
                message.setText(text);
                smtp.send(message);
            }
        } catch (RestClientResponseException e) {
            // Provider response bodies can contain addresses; never log them or expose them to clients.
            LOG.warn("Recovery email rejected by Resend (HTTP {}).", e.getStatusCode().value());
            throw deliveryFailure();
        } catch (RestClientException | MailException e) {
            LOG.warn("Recovery email delivery failed ({}).", e.getClass().getSimpleName());
            throw deliveryFailure();
        }
    }

    private static ApiErrors.Failure deliveryFailure() {
        return new ApiErrors.Failure(503, "Unable to send the recovery email. Please try again later.");
    }
}
