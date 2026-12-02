package com.balansync.api;

import java.net.SocketTimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

@ExtendWith(OutputCaptureExtension.class)
class RecoveryEmailSenderTest {
    private final JavaMailSender smtp = mock(JavaMailSender.class);
    private MockRestServiceServer server;
    private RestClient client;
    private RecoveryEmailSender sender;

    @BeforeEach void setup() {
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = builder.build();
        sender = new RecoveryEmailSender(smtp, client, "resend", "re_test_private", "BalanSync <reset@example.com>");
    }

    @Test void sendsAuthenticatedJsonWithCodeAndExpiryOverHttps() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer re_test_private"))
                .andExpect(header("User-Agent", "BalanSync/1.0"))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                    {"from":"BalanSync <reset@example.com>","to":["person@example.com"],
                     "subject":"BalanSync password reset",
                     "text":"Your BalanSync verification code is 012345. It expires in 10 minutes. If you did not request this, ignore this email."}
                    """))
                .andRespond(withSuccess("{\"id\":\"email-id\"}", MediaType.APPLICATION_JSON));
        sender.send("person@example.com", "012345");
        server.verify();
        verifyNoInteractions(smtp);
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 401, 403, 429, 500})
    void providerFailuresAreSanitizedAndNeverFallBackToSmtp(int status, CapturedOutput output) {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withStatus(HttpStatusCode.valueOf(status))
                        .body("private-recipient@example.com re_test_private code=012345"));
        var failure = assertThrows(ApiErrors.Failure.class, () -> sender.send("person@example.com", "012345"));
        assertEquals(503, failure.status);
        assertEquals("Unable to send the recovery email. Please try again later.", failure.getMessage());
        assertFalse(output.getAll().contains("private-recipient"));
        assertFalse(output.getAll().contains("re_test_private"));
        assertFalse(output.getAll().contains("012345"));
        server.verify();
        verifyNoInteractions(smtp);
    }

    @Test void networkTimeoutReturnsRetryableErrorWithoutRetrying() {
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withException(new SocketTimeoutException("private detail")));
        var failure = assertThrows(ApiErrors.Failure.class, () -> sender.send("person@example.com", "012345"));
        assertEquals(503, failure.status);
        assertFalse(failure.getMessage().contains("private detail"));
        server.verify();
        verifyNoInteractions(smtp);
    }

    @Test void missingConfigurationAndUnknownProvidersNeverSend() {
        for (String[] config : new String[][] {
                {"resend", "", "sender@example.com"}, {"resend", "re_test", " "},
                {"unknown", "re_test", "sender@example.com"}, {"smtp", "", ""}}) {
            var unconfigured = new RecoveryEmailSender(smtp, client, config[0], config[1], config[2]);
            var failure = assertThrows(ApiErrors.Failure.class, () -> unconfigured.send("person@example.com", "012345"));
            assertEquals(503, failure.status);
            assertTrue(failure.getMessage().startsWith("Email recovery is not configured."));
        }
        server.verify();
        verifyNoInteractions(smtp);
    }

    @Test void smtpRemainsAvailableWhenExplicitlySelected() {
        var smtpSender = new RecoveryEmailSender(smtp, client, "smtp", "", "sender@example.com");
        smtpSender.send("person@example.com", "012345");
        var message = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(smtp).send(message.capture());
        assertEquals("sender@example.com", message.getValue().getFrom());
        assertArrayEquals(new String[]{"person@example.com"}, message.getValue().getTo());
        assertTrue(message.getValue().getText().contains("012345"));
        server.verify();
    }

    @Test void gmailSelectionUsesGmailWithoutResendKeyOrSmtp() {
        var gmail = mock(GmailEmailSender.class);
        var gmailSender = new RecoveryEmailSender(smtp, client, "gmail", "", "BalanSync <sender@gmail.com>", gmail);
        gmailSender.send("recipient@example.com", "012345");
        verify(gmail).requireConfigured();
        verify(gmail).send(eq("recipient@example.com"), eq("BalanSync password reset"), contains("012345"));
        verifyNoInteractions(smtp);
        server.verify();
    }
}
