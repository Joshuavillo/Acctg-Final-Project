package com.balansync.api;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** Sends from the Gmail mailbox that granted OAuth consent, over HTTPS (no SMTP). */
@Service
class GmailEmailSender {
    private static final Logger LOG = LoggerFactory.getLogger(GmailEmailSender.class);
    private final RestClient http;
    private final String clientId;
    private final String clientSecret;
    private final String refreshToken;
    private final String from;
    private final Clock clock;
    private String accessToken = "";
    private Instant validUntil = Instant.EPOCH;

    @Autowired
    GmailEmailSender(RestClient.Builder builder,
            @Value("${balansync.mail.gmail.client-id}") String clientId,
            @Value("${balansync.mail.gmail.client-secret}") String clientSecret,
            @Value("${balansync.mail.gmail.refresh-token}") String refreshToken,
            @Value("${balansync.mail.from}") String from) {
        this(RecoveryEmailSender.deliveryClient(builder), clientId, clientSecret, refreshToken, from, Clock.systemUTC());
    }

    GmailEmailSender(RestClient http, String clientId, String clientSecret, String refreshToken, String from, Clock clock) {
        this.http = http;
        this.clientId = clientId.trim();
        this.clientSecret = clientSecret.trim();
        this.refreshToken = refreshToken.trim();
        this.from = from.trim();
        this.clock = clock;
    }

    void requireConfigured() {
        if (clientId.isBlank() || clientSecret.isBlank() || refreshToken.isBlank() || from.isBlank())
            throw new ApiErrors.Failure(503, "Email recovery is not configured. Contact the app administrator.");
    }

    // Cache short-lived access tokens in memory and refresh before expiry.
    private synchronized String accessToken() {
        if (!accessToken.isBlank() && clock.instant().isBefore(validUntil)) return accessToken;
        var form = new LinkedMultiValueMap<String, String>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("refresh_token", refreshToken);
        form.add("grant_type", "refresh_token");
        var response = http.post().uri("https://oauth2.googleapis.com/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
                .retrieve().toEntity(JsonNode.class);
        JsonNode body = response.getBody();
        if (!response.getStatusCode().is2xxSuccessful() || body == null
                || !body.path("access_token").isTextual() || body.path("access_token").asText().isBlank()
                || !body.path("token_type").asText().equalsIgnoreCase("Bearer")
                || !body.path("expires_in").canConvertToLong() || body.path("expires_in").asLong() <= 0) {
            LOG.warn("Recovery email Gmail authorization returned an invalid token response.");
            throw deliveryFailure();
        }
        accessToken = body.path("access_token").asText();
        // Google normally returns 3600 seconds. Bound caching even for an unexpected response.
        validUntil = clock.instant().plusSeconds(Math.max(0, Math.min(3600, body.path("expires_in").asLong()) - 60));
        return accessToken;
    }

    void send(String recipient, String subject, String code) {
        requireConfigured();
        String phase = "message preparation";
        try {
            var message = new MimeMessage(Session.getInstance(new Properties()));
            message.setFrom(address(from));
            message.setRecipient(Message.RecipientType.TO, address(recipient));
            message.setSubject(subject, "UTF-8");
            RecoveryEmailTemplate.apply(message, code);
            message.saveChanges();
            var bytes = new ByteArrayOutputStream();
            message.writeTo(bytes);
            String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
            phase = "authorization";
            String token = accessToken();
            phase = "delivery";
            // Never replay a send: an HTTP timeout can happen after Google accepts the email.
            var response = http.post().uri("https://gmail.googleapis.com/gmail/v1/users/me/messages/send")
                    .headers(headers -> headers.setBearerAuth(token))
                    .contentType(MediaType.APPLICATION_JSON).body(Map.of("raw", raw))
                    .retrieve().toBodilessEntity();
            if (!response.getStatusCode().is2xxSuccessful()) {
                LOG.warn("Recovery email rejected by Gmail during delivery (HTTP {}).", response.getStatusCode().value());
                throw deliveryFailure();
            }
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 401) {
                synchronized (this) { accessToken = ""; validUntil = Instant.EPOCH; }
            }
            // Never expose response bodies, tokens, addresses, codes, or exception messages.
            LOG.warn("Recovery email rejected by Gmail during {} (HTTP {}).", phase, e.getStatusCode().value());
            throw deliveryFailure();
        } catch (RestClientException | MessagingException | IOException e) {
            LOG.warn("Recovery email Gmail {} failed ({}).", phase, e.getClass().getSimpleName());
            throw deliveryFailure();
        }
    }

    private static InternetAddress address(String value) throws MessagingException {
        if (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0)
            throw new MessagingException("Invalid address");
        InternetAddress address = new InternetAddress(value, true);
        address.validate();
        return address;
    }

    private static ApiErrors.Failure deliveryFailure() {
        return new ApiErrors.Failure(503, "Unable to send the recovery email. Please try again later.");
    }
}
