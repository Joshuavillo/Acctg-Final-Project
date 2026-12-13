package com.balansync.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Each test registers uniquely named accounts in an isolated in-memory database.
// No production/local MySQL URL or credentials are read by this test.
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:balansync_api;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa", "spring.datasource.password=",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.sql.init.mode=always",
    "debug=false", "logging.level.org.springframework=WARN", "logging.level.com.balansync=WARN"
})
@AutoConfigureMockMvc
class UserIsolationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoSpyBean JdbcTemplate db;

    record User(String name, String token, long id) { }
    private static final String PASSWORD = "TestPassword123!";

    private User register() throws Exception {
        String name = "test_" + UUID.randomUUID().toString().replace("-", "");
        request(post("/auth/register"), null, Map.of("fullName", "API test", "username", name,
            "email", name + "@example.invalid", "phone", "", "password", PASSWORD), 201);
        JsonNode result = request(post("/auth/login"), null,
            Map.of("identifier", name, "password", PASSWORD), 200);
        return new User(name, result.path("token").asText(), result.path("session").path("userId").asLong());
    }

    private JsonNode request(MockHttpServletRequestBuilder request, String token, Object body, int status) throws Exception {
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (body != null) request.contentType("application/json").content(json.writeValueAsBytes(body));
        byte[] response = mvc.perform(request).andExpect(status().is(status)).andReturn().getResponse().getContentAsByteArray();
        return response.length == 0 ? json.nullNode() : json.readTree(response);
    }

    private Map<String,Object> entry(String debit) {
        return Map.of("date", "2026-11-26", "entryNumber", "JE-new", "description", "Test investment",
            "debitAccount", debit, "creditAccount", "Owner's Capital", "amount", "125.50");
    }

    @Test void loginSeedsOnceInOneWriteAndPreservesCustomizedAccounts() throws Exception {
        String name = "fast_" + UUID.randomUUID().toString().replace("-", "");
        request(post("/auth/register"), null, Map.of("fullName", "Login test", "username", name,
            "email", name + "@example.invalid", "phone", "", "password", PASSWORD), 201);
        org.mockito.Mockito.clearInvocations(db);
        var first = request(post("/auth/login"), null, Map.of("identifier", name, "password", PASSWORD), 200);
        assertEquals(DefaultAccounts.values().size(), first.path("session").path("accounts").size());
        assertEquals(1, accountInsertCount(), "First login should use a single multi-row insert");
        long owner = first.path("session").path("userId").asLong();
        db.update("UPDATE accounting_accounts SET name='Petty Cash',category='Custom cash' WHERE user_id=? AND number='1000'", owner);
        // A custom account can already use a starter account's name under another number.
        db.update("UPDATE accounting_accounts SET number='9999' WHERE user_id=? AND number='1200'", owner);
        org.mockito.Mockito.clearInvocations(db);
        var repeat = request(post("/auth/login"), null, Map.of("identifier", name, "password", PASSWORD), 200);
        assertEquals(0, accountInsertCount(), "Returning users must not rewrite starter accounts");
        assertEquals(DefaultAccounts.values().size(), repeat.path("session").path("accounts").size());
        assertTrue(repeat.path("session").path("accounts").toString().contains("Petty Cash"));
        assertTrue(repeat.path("session").path("accounts").toString().contains("Custom cash"));
        db.update("DELETE FROM accounting_accounts WHERE user_id=? AND number='1500'", owner);
        org.mockito.Mockito.clearInvocations(db);
        var repaired = request(get("/me"), repeat.path("token").asText(), null, 200);
        assertEquals(1, accountInsertCount());
        assertEquals(DefaultAccounts.values().size(), repaired.path("accounts").size());
        assertTrue(repaired.path("accounts").toString().contains("Petty Cash"));
    }

    @Test void referenceAccountsAreAddedOnceWithoutReplacingExistingAccountsOrEntries() throws Exception {
        User user = register();
        var savedEntries = request(post("/entries"), user.token(),
                Map.of("entries", new Object[]{entry("Cash")}), 200);
        // Simulate a book created with the original 17-account chart.
        db.update("DELETE FROM accounting_accounts WHERE user_id=? AND number IN "
                + "('103','106','152','153','154','155','156','203','205','206',"
                + "'501','502','504','505','506','507','508','512')", user.id());
        assertEquals(17, db.queryForObject("SELECT COUNT(*) FROM accounting_accounts WHERE user_id=?", Integer.class, user.id()));
        // Preserve a reused reference number and an inactive account with an equivalent title.
        db.update("INSERT INTO accounting_accounts(user_id,number,name,type,category,normal_balance) VALUES "
                + "(?,'103','Custom reserve','Asset','Custom classification','Credit'),"
                + "(?,'9001','  accumulated   depreciation-equipment  ','Asset','Existing equipment','Credit')",
                user.id(), user.id());
        db.update("INSERT INTO user_settings(user_id,setting_key,setting_value) VALUES(?,'accountActive.9001','false')", user.id());
        org.mockito.Mockito.clearInvocations(db);

        var result = request(post("/auth/login"), null,
                Map.of("identifier", user.name(), "password", PASSWORD), 200);
        var session = result.path("session");
        assertEquals(35, session.path("accounts").size());
        assertEquals(1, accountInsertCount(), "Only the 16 missing accounts should be added in one write");
        assertEquals(savedEntries, session.path("entries"), "Adding accounts must preserve journal entries");
        var byNumber = new java.util.HashMap<String,JsonNode>();
        session.path("accounts").forEach(account -> byNumber.put(account.path("number").asText(), account));
        assertEquals("Custom reserve", byNumber.get("103").path("name").asText());
        assertEquals("Custom classification", byNumber.get("103").path("category").asText());
        assertFalse(byNumber.containsKey("152"), "An equivalent title under another number must be skipped");
        assertEquals("  accumulated   depreciation-equipment  ", byNumber.get("9001").path("name").asText());
        assertEquals("Existing equipment", byNumber.get("9001").path("category").asText());
        assertFalse(byNumber.get("9001").path("active").asBoolean());
        assertEquals("Prepaid Rent", byNumber.get("106").path("name").asText());
        assertEquals("Credit", byNumber.get("154").path("normalBalance").asText());
        assertEquals("Credit", byNumber.get("156").path("normalBalance").asText());
        assertEquals("Other Expense", byNumber.get("508").path("category").asText());
        assertEquals("Bad Debts Expense", byNumber.get("512").path("name").asText());

        org.mockito.Mockito.clearInvocations(db);
        var repeat = request(get("/me"), result.path("token").asText(), null, 200);
        assertEquals(session, repeat);
        assertEquals(0, accountInsertCount(), "Reloading must not add duplicates or rewrite existing accounts");
    }

    private long accountInsertCount() {
        return org.mockito.Mockito.mockingDetails(db).getInvocations().stream()
            .filter(call -> call.getMethod().getName().equals("update") && call.getMethod().isVarArgs()
                && call.getArguments().length > 0
                && call.getArguments()[0] instanceof String sql && sql.startsWith("INSERT INTO accounting_accounts"))
            .count();
    }

    @Test void signInRequiredAndOwnerCannotBeSuppliedByClient() throws Exception {
        for (String path : new String[]{"/me", "/accounts", "/entries", "/settings"})
            request(get(path), null, null, 401);
        User a = register();
        request(post("/auth/login"), null, Map.of("identifier", a.name(), "password", "wrong"), 401);
        request(put("/settings"), a.token(), Map.of("companyName", "Private company"), 200);
        User b = register();
        assertFalse(request(get("/settings"), b.token(), null, 200).has("companyName"));
        request(post("/entries"), a.token(), Map.of("userId", b.id(), "entries", new Object[]{entry("Cash")}), 400);
        assertEquals(0, request(get("/entries"), b.token(), null, 200).size());
        assertEquals("Private company", request(get("/settings"), a.token(), null, 200).path("companyName").asText());
    }

    @Test void journalAndAccountsRemainPrivateAndInvalidBatchRollsBack() throws Exception {
        User a = register(), b = register();
        request(post("/accounts"), a.token(), Map.of("number", "9999", "name", "Private cash",
            "type", "Asset", "category", "Current Asset", "normalBalance", "Debit", "active", true), 200);
        JsonNode saved = request(post("/entries"), a.token(), Map.of("entries", new Object[]{entry("Private cash")}), 200);
        long id = Long.parseLong(saved.get(0).path("entryNumber").asText().substring(3));
        assertEquals(0, request(get("/entries"), b.token(), null, 200).size());
        assertFalse(request(get("/accounts"), b.token(), null, 200).toString().contains("Private cash"));
        request(delete("/entries/" + id), b.token(), null, 404);
        request(put("/entries/" + id), b.token(), entry("Cash"), 404);
        request(post("/entries"), b.token(), Map.of("entries", new Object[]{entry("Private cash")}), 400);
        request(post("/entries"), a.token(), Map.of("entries", new Object[]{entry("Cash"), entry("Missing account")}), 400);
        assertEquals(1, request(get("/entries"), a.token(), null, 200).size());
        request(delete("/entries/" + id), a.token(), null, 200);
        assertEquals(0, request(get("/entries"), a.token(), null, 200).size());
    }

    @Test void passwordChangeLogoutAndDeletionRevokeSessionsWithoutAffectingOtherUsers() throws Exception {
        User a = register(), b = register();
        String secondToken = request(post("/auth/login"), null,
            Map.of("identifier", a.name(), "password", PASSWORD), 200).path("token").asText();
        JsonNode change = request(put("/me/password"), a.token(),
            Map.of("currentPassword", PASSWORD, "newPassword", "ChangedPassword123!"), 200);
        String newToken = change.path("token").asText();
        request(get("/me"), a.token(), null, 401);
        request(get("/me"), secondToken, null, 401);
        request(get("/me"), newToken, null, 200);
        request(delete("/me"), newToken, Map.of("password", "wrong"), 400);
        request(post("/entries"), newToken, Map.of("entries", new Object[]{entry("Cash")}), 200);
        request(put("/settings"), newToken, Map.of("companyName", "Delete test"), 200);
        request(delete("/me"), newToken, Map.of("password", "ChangedPassword123!"), 200);
        request(get("/me"), newToken, null, 401);
        for (String table : new String[]{"accounting_accounts", "accounting_entries", "user_settings", "api_sessions"})
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE user_id=?", Integer.class, a.id()));
        assertEquals(b.id(), request(get("/me"), b.token(), null, 200).path("userId").asLong());
        request(post("/auth/logout"), b.token(), null, 200);
        request(get("/me"), b.token(), null, 401);
    }

    @Test void databaseRejectsOrphanedAndCrossOwnerRecords() throws Exception {
        User a = register(), b = register();
        request(post("/accounts"), a.token(), Map.of("number", "9999", "name", "Only A owns this",
            "type", "Asset", "category", "Current Asset", "normalBalance", "Debit", "active", true), 200);
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () ->
            db.update("INSERT INTO user_settings(user_id,setting_key,setting_value) VALUES(-1,'companyName','orphan')"));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () ->
            db.update("INSERT INTO accounting_entries(user_id,entry_date,description,debit_account,credit_account,amount) VALUES(?,CURRENT_DATE,'Invalid owner','Only A owns this','Cash',1)", b.id()));
    }
}
