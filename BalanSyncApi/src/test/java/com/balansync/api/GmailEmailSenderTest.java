package com.balansync.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.Session;
import jakarta.mail.Multipart;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayInputStream;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

@ExtendWith(OutputCaptureExtension.class)
class GmailEmailSenderTest {
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String SEND_URL = "https://gmail.googleapis.com/gmail/v1/users/me/messages/send";
    private static final String TOKEN = "{\"access_token\":\"private-access\",\"token_type\":\"Bearer\",\"expires_in\":3600}";
    private static final String FROM = "BalanSync <balansync.noreply@gmail.com>";
    private final Clock clock = mock(Clock.class);
    private MockRestServiceServer server;
    private RestClient client;
    private GmailEmailSender sender;

    @BeforeEach void setup() {
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = builder.build();
        when(clock.instant()).thenReturn(Instant.parse("2026-12-02T00:00:00Z"));
        sender = new GmailEmailSender(client, "client-id", "private-secret", "private-refresh", FROM, clock);
    }

    @Test void sendsMimeFromGmailToAnotherRecipientAndCachesAccessToken() {
        server.expect(requestTo(TOKEN_URL)).andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string("client_id=client-id&client_secret=private-secret&refresh_token=private-refresh&grant_type=refresh_token"))
                .andRespond(withSuccess(TOKEN, MediaType.APPLICATION_JSON));
        for (int i = 0; i < 2; i++) {
            server.expect(requestTo(SEND_URL)).andExpect(method(HttpMethod.POST))
                    .andExpect(header("Authorization", "Bearer private-access"))
                    .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                    .andExpect(request -> {
                        var payload = new ObjectMapper().readTree(((MockClientHttpRequest) request).getBodyAsBytes());
                        byte[] raw = Base64.getUrlDecoder().decode(payload.path("raw").asText());
                        try {
                            var message = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw));
                            assertEquals("balansync.noreply@gmail.com", ((InternetAddress)message.getFrom()[0]).getAddress());
                            assertEquals("BalanSync", ((InternetAddress)message.getFrom()[0]).getPersonal());
                            assertEquals("another-user@example.com", ((InternetAddress)message.getAllRecipients()[0]).getAddress());
                            assertEquals("BalanSync password reset", message.getSubject());
                            assertTrue(message.isMimeType("multipart/related"));
                            var related = (Multipart) message.getContent();
                            assertEquals(2, related.getCount());
                            assertTrue(related.getBodyPart(0).isMimeType("multipart/alternative"));
                            var alternative = (Multipart) related.getBodyPart(0).getContent();
                            assertEquals(2, alternative.getCount());
                            assertTrue(alternative.getBodyPart(0).isMimeType("text/plain"));
                            assertTrue(alternative.getBodyPart(0).getContent().toString().contains("012345"));
                            assertTrue(alternative.getBodyPart(1).isMimeType("text/html"));
                            String html = alternative.getBodyPart(1).getContent().toString();
                            assertTrue(html.contains("Verify your email"));
                            assertTrue(html.contains("012345"));
                            assertTrue(html.contains("Expires in 10 minutes"));
                            assertTrue(html.contains("cid:balansync-brand"));
                            assertFalse(html.contains("{{"));
                            var banner = related.getBodyPart(1);
                            assertTrue(banner.isMimeType("image/png"));
                            assertEquals("inline", banner.getDisposition());
                            assertEquals("<balansync-brand>", banner.getHeader("Content-ID")[0]);
                            try (var stream = banner.getInputStream()) {
                                var image = javax.imageio.ImageIO.read(stream);
                                assertNotNull(image);
                                assertEquals(1200, image.getWidth());
                                assertEquals(320, image.getHeight());
                            }
                        } catch (jakarta.mail.MessagingException e) { throw new AssertionError(e); }
                    }).andRespond(withSuccess("{\"id\":\"sent-id\"}", MediaType.APPLICATION_JSON));
        }
        sender.send("another-user@example.com", "BalanSync password reset", "012345");
        sender.send("another-user@example.com", "BalanSync password reset", "012345");
        server.verify();
    }

    @Test void refreshesExpiredTokenBeforeNextDelivery() {
        for (int i = 0; i < 2; i++) {
            server.expect(requestTo(TOKEN_URL)).andRespond(withSuccess(TOKEN, MediaType.APPLICATION_JSON));
            server.expect(requestTo(SEND_URL)).andRespond(withSuccess());
        }
        sender.send("person@example.com", "Recovery", "012345");
        when(clock.instant()).thenReturn(Instant.parse("2026-12-02T01:00:00Z"));
        sender.send("person@example.com", "Recovery", "012345");
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 401, 403, 429, 500})
    void rejectedSendsAreNotRetriedAndDoNotExposePrivateDetails(int status, CapturedOutput output) {
        server.expect(requestTo(TOKEN_URL)).andRespond(withSuccess(TOKEN, MediaType.APPLICATION_JSON));
        server.expect(requestTo(SEND_URL)).andRespond(withStatus(HttpStatusCode.valueOf(status))
                .body("private-secret private-refresh private-access person@example.com 012345"));
        var failure = assertThrows(ApiErrors.Failure.class, () -> sender.send("person@example.com", "Recovery", "012345"));
        assertEquals(503, failure.status);
        assertEquals("Unable to send the recovery email. Please try again later.", failure.getMessage());
        assertFalse(output.getAll().contains("private-"));
        assertFalse(output.getAll().contains("person@example.com"));
        assertFalse(output.getAll().contains("012345"));
        server.verify();
    }

    @Test void revokedConsentDoesNotAttemptEmailDelivery(CapturedOutput output) {
        server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatusCode.valueOf(400))
                .body("{\"error\":\"invalid_grant\",\"description\":\"private-refresh\"}"));
        assertThrows(ApiErrors.Failure.class, () -> sender.send("person@example.com", "Recovery", "012345"));
        assertTrue(output.getAll().contains("authorization (HTTP 400)"));
        assertFalse(output.getAll().contains("private-refresh"));
        server.verify();
    }

    @Test void invalidTokenResponseDoesNotAttemptEmailDelivery() {
        server.expect(requestTo(TOKEN_URL)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        assertThrows(ApiErrors.Failure.class, () -> sender.send("person@example.com", "Recovery", "012345"));
        server.verify();
    }

    @Test void sendTimeoutIsNotRetried() {
        server.expect(requestTo(TOKEN_URL)).andRespond(withSuccess(TOKEN, MediaType.APPLICATION_JSON));
        server.expect(requestTo(SEND_URL)).andRespond(withException(new SocketTimeoutException("private detail")));
        assertThrows(ApiErrors.Failure.class, () -> sender.send("person@example.com", "Recovery", "012345"));
        server.verify();
    }

    @Test void missingCredentialsAndInjectedAddressCannotSend() {
        for (int missing = 0; missing < 4; missing++) {
            String[] settings = {"id", "secret", "refresh", FROM}; settings[missing] = " ";
            var incomplete = new GmailEmailSender(client, settings[0], settings[1], settings[2], settings[3], clock);
            var failure = assertThrows(ApiErrors.Failure.class, () -> incomplete.send("person@example.com", "Recovery", "012345"));
            assertTrue(failure.getMessage().startsWith("Email recovery is not configured."));
        }
        assertThrows(ApiErrors.Failure.class,
                () -> sender.send("person@example.com\r\nBcc: other@example.com", "Recovery", "012345"));
        server.verify();
    }
}
