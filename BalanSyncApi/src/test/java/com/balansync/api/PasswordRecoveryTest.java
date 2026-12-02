package com.balansync.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:recovery;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.sql.init.mode=always",
    "debug=false", "logging.level.org.springframework=WARN", "logging.level.com.balansync=WARN"
})
@AutoConfigureMockMvc
class PasswordRecoveryTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @MockitoBean RecoveryEmailSender mail;
    private static final String PASSWORD = "TestPassword123!";

    private String register() throws Exception {
        String email = "reset_" + UUID.randomUUID().toString().replace("-", "") + "@example.invalid";
        postJson("/auth/register", Map.of("fullName", "Recovery test", "username", email.split("@")[0],
                "email", email, "phone", "", "password", PASSWORD), 201);
        return email;
    }

    private JsonNode postJson(String path, Object body, int status) throws Exception {
        String response = mvc.perform(post(path).contentType("application/json").content(json.writeValueAsBytes(body)))
                .andExpect(status().is(status)).andReturn().getResponse().getContentAsString();
        return response.isEmpty() ? json.nullNode() : json.readTree(response);
    }

    @Test void deliveredCodeResetsPasswordAndRevokesExistingSessions() throws Exception {
        String email = register();
        String session = postJson("/auth/login", Map.of("identifier", email, "password", PASSWORD), 200)
                .path("token").asText();
        JsonNode response = postJson("/auth/reset/request", Map.of("email", email), 200);
        String challenge = response.path("challenge").asText();
        var code = ArgumentCaptor.forClass(String.class);
        verify(mail).send(eq(email), code.capture());
        assertTrue(code.getValue().matches("\\d{6}"));
        assertFalse(response.has("code"));
        String stored = db.queryForObject("SELECT code_hash FROM api_password_resets WHERE challenge_hash=?",
                String.class, AuthService.digest(challenge));
        assertEquals(AuthService.digest(challenge + ":" + code.getValue()), stored);
        var verified = postJson("/auth/reset/verify", Map.of("challenge", challenge, "code", code.getValue()), 200);
        assertEquals("OK", verified.path("status").asText());
        var finish = Map.of("challenge", challenge, "resetToken", verified.path("resetToken").asText(),
                "newPassword", "NewPassword123!");
        postJson("/auth/reset/finish", finish, 200);
        postJson("/auth/login", Map.of("identifier", email, "password", PASSWORD), 401);
        postJson("/auth/login", Map.of("identifier", email, "password", "NewPassword123!"), 200);
        mvc.perform(get("/me").header("Authorization", "Bearer " + session)).andExpect(status().isUnauthorized());
        postJson("/auth/reset/finish", finish, 400);
    }

    @Test void unknownEmailIsRejectedWithoutCreatingChallengeOrSendingEmail() throws Exception {
        int resetsBefore = db.queryForObject("SELECT COUNT(*) FROM api_password_resets", Integer.class);
        var response = postJson("/auth/reset/request", Map.of("email", UUID.randomUUID() + "@gmail.com"), 400);
        assertFalse(response.has("challenge"));
        assertEquals("No account is registered with that email address.", response.path("message").asText());
        assertEquals(resetsBefore, db.queryForObject("SELECT COUNT(*) FROM api_password_resets", Integer.class));
        verifyNoInteractions(mail);
    }

    @Test void malformedEmailsAreRejectedBeforeSendingOrCreatingChallenge() throws Exception {
        int resetsBefore = db.queryForObject("SELECT COUNT(*) FROM api_password_resets", Integer.class);
        for (String email : new String[]{"", " ", "not-an-email", "person@", "@gmail.com", "person@gmail",
                "person@@gmail.com", "person name@gmail.com", ".person@gmail.com", "person..name@gmail.com",
                "person@-gmail.com", "person@gmail..com", "x".repeat(192) + "@gmail.com"}) {
            var response = postJson("/auth/reset/request", Map.of("email", email), 400);
            assertEquals("Please enter a valid email address.", response.path("message").asText(), email);
            assertFalse(response.has("challenge"));
        }
        postJson("/auth/reset/request", Map.of(), 400);
        assertEquals(resetsBefore, db.queryForObject("SELECT COUNT(*) FROM api_password_resets", Integer.class));
        verifyNoInteractions(mail);
    }

    @Test void registeredEmailWithSurroundingWhitespaceCanRequestCode() throws Exception {
        String email = register();
        var response = postJson("/auth/reset/request", Map.of("email", "  " + email + "  "), 200);
        assertFalse(response.path("challenge").asText().isBlank());
        verify(mail).send(eq(email), matches("[0-9]{6}"));
    }

    @Test void deliveryFailureRollsBackReplacementAndPreservesPreviousChallenge() throws Exception {
        String email = register();
        String challenge = postJson("/auth/reset/request", Map.of("email", email), 200).path("challenge").asText();
        var code = ArgumentCaptor.forClass(String.class);
        verify(mail).send(eq(email), code.capture());
        doThrow(new ApiErrors.Failure(503, "Unable to send the recovery email. Please try again later."))
                .when(mail).send(eq(email), anyString());
        postJson("/auth/reset/request", Map.of("email", email), 503);
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM api_password_resets WHERE user_id=(SELECT id FROM users WHERE email=?)",
                Integer.class, email));
        assertEquals("OK", postJson("/auth/reset/verify", Map.of("challenge", challenge, "code", code.getValue()), 200)
                .path("status").asText());
    }

    @Test void missingProviderSettingsReturnConfigurationError() throws Exception {
        String email = register();
        doThrow(new ApiErrors.Failure(503, "Email recovery is not configured. Contact the app administrator."))
                .when(mail).requireConfigured();
        var response = postJson("/auth/reset/request", Map.of("email", email), 503);
        assertTrue(response.path("message").asText().startsWith("Email recovery is not configured."));
        verify(mail, never()).send(anyString(), anyString());
    }
}
