package com.balansync.mobile;

import static org.junit.jupiter.api.Assertions.*;
import com.sun.net.httpserver.HttpServer;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ApiBookServiceTest {
    private static final String SESSION = """
        {"fullName":"Mobile Tester","accounts":[
          {"number":"100","name":"Cash","type":"Asset","normalBalance":"Debit","active":true},
          {"number":"400","name":"Service Revenue","type":"Revenue","normalBalance":"Credit","active":true}],
         "entries":[{"entryNumber":"JE-00001","date":"2026-11-30","description":"Service",
           "debitAccount":"Cash","creditAccount":"Service Revenue","amount":1234567890123456.78}]}
        """;
    private static final String LOGIN = "{\"token\":\"test-token\",\"session\":" + SESSION + "}";
    record Call(String method, String path, String authorization, String body) { }
    record Reply(int status, String body) { }
    @FunctionalInterface interface Handler { Reply handle(Call call) throws Exception; }

    private static final class Server implements AutoCloseable {
        final HttpServer server; final List<Call> calls = new CopyOnWriteArrayList<>();
        Server(Handler handler) throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                Call call = new Call(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("Authorization"),
                        new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                calls.add(call);
                try {
                    Reply reply = handler.handle(call);
                    if (reply.status == 302) exchange.getResponseHeaders().set("Location", "/redirect-target");
                    byte[] bytes = reply.body.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(reply.status, bytes.length == 0 ? -1 : bytes.length);
                    if (bytes.length > 0) exchange.getResponseBody().write(bytes);
                } catch (Exception failure) { exchange.sendResponseHeaders(500, -1); }
                finally { exchange.close(); }
            });
            server.start();
        }
        ApiBookService client() { return new ApiBookService("http://127.0.0.1:" + server.getAddress().getPort(), true); }
        public void close() { server.stop(0); }
    }

    private static <T> T await(CompletionStage<T> stage) throws Exception { return stage.toCompletableFuture().get(5, TimeUnit.SECONDS); }

    @Test void adminRoleIsOnlineOnlyAndRevocationRemovesAccess() throws Exception {
        try (Server server = new Server(call -> call.path.equals("/auth/login")
                ? new Reply(200, LOGIN.replace("\"token\":", "\"admin\":true,\"token\":"))
                : new Reply(403, "{}")); ApiBookService api = server.client()) {
            assertFalse(api.isAdmin()); await(api.signIn("Josh","test-password")); assertTrue(api.isAdmin());
            assertThrows(ExecutionException.class, () -> await(api.admin("GET","/admin/overview",null)));
            assertFalse(api.isAdmin()); int calls = server.calls.size();
            assertThrows(ExecutionException.class, () -> await(api.admin("GET","/admin/users",null)));
            assertEquals(calls,server.calls.size()); api.signOut(); assertFalse(api.isAdmin());
        }
    }

    @Test void authenticatesLoadsExactAmountsAndWritesServerEntryNumbers() throws Exception {
        ObjectMapper json = new ObjectMapper();
        try (Server server = new Server(call -> switch (call.path) {
            case "/auth/login" -> new Reply(200, LOGIN);
            case "/me" -> new Reply(200, SESSION);
            case "/entries" -> new Reply(200, "[" + json.readTree(SESSION).path("entries").path(0) + "]");
            case "/entries/1" -> new Reply(200, "");
            default -> new Reply(200, "");
        }); ApiBookService api = server.client()) {
            BookSnapshot book = await(api.signIn("tester", "private-test-password"));
            assertEquals(new BigDecimal("1234567890123456.78"), book.entries().get(0).amount());
            assertEquals(2, book.accounts().size());
            assertEquals("Mobile Tester", await(api.refresh()).displayName());
            var draft = new BookSnapshot.Entry("JE-NEW", LocalDate.of(2026, 11, 30), "Service", "Cash", "Service Revenue", new BigDecimal("12.34"));
            var saved = await(api.save(draft, false));
            assertEquals("JE-00001", saved.number());
            await(api.delete(saved));
            Call write = server.calls.stream().filter(c -> c.path.equals("/entries")).findFirst().orElseThrow();
            assertEquals("Bearer test-token", write.authorization);
            assertEquals(new BigDecimal("12.34"), json.readTree(write.body).path("entries").path(0).path("amount").decimalValue());
            assertTrue(server.calls.stream().anyMatch(c -> c.method.equals("DELETE") && c.path.equals("/entries/1")));
            api.signOut();
            assertThrows(ExecutionException.class, () -> await(api.refresh()));
            assertEquals(1, server.calls.stream().filter(c -> c.path.equals("/me")).count());
        }
    }

    @Test void failedWritesAreNotReplayedAndUnauthorizedSessionsAreCleared() throws Exception {
        AtomicInteger reads = new AtomicInteger();
        try (Server server = new Server(call -> {
            if (call.path.equals("/auth/login")) return new Reply(200, LOGIN);
            if (call.path.equals("/entries")) return new Reply(503, "{\"message\":\"SECRET SQL failure\"}");
            if (call.path.equals("/me")) { reads.incrementAndGet(); return new Reply(401, "{}"); }
            return new Reply(200, "");
        }); ApiBookService api = server.client()) {
            var book = await(api.signIn("tester", "password"));
            var failed = assertThrows(ExecutionException.class, () -> await(api.save(book.entries().get(0), false)));
            assertFalse(failed.getCause().getMessage().contains("SECRET"));
            assertEquals(1, server.calls.stream().filter(c -> c.path.equals("/entries")).count());
            assertThrows(ExecutionException.class, () -> await(api.refresh()));
            assertThrows(ExecutionException.class, () -> await(api.refresh()));
            assertEquals(1, reads.get());
        }
    }

    @Test void rejectsInsecureUrlsAndDoesNotForwardCredentialsOnRedirect() throws Exception {
        for (String url : List.of("http://example.com", "https://name:password@example.com", "https://example.com?token=secret", "https://example.com/path"))
            assertThrows(IllegalArgumentException.class, () -> new ApiBookService(url));
        try (Server server = new Server(call -> new Reply(302, "")); ApiBookService api = server.client()) {
            assertThrows(ExecutionException.class, () -> await(api.signIn("tester", "password")));
            assertEquals(1, server.calls.size());
        }
    }

    @Test void passwordRecoveryUsesServerChallengeAndTokenWithoutLogin() throws Exception {
        ObjectMapper json = new ObjectMapper();
        AtomicInteger attempts = new AtomicInteger();
        try (Server server = new Server(call -> switch (call.path) {
            case "/auth/reset/request" -> new Reply(200, "{\"challenge\":\"challenge-1\"}");
            case "/auth/reset/verify" -> attempts.incrementAndGet() == 1
                    ? new Reply(200, "{\"status\":\"WRONG\",\"attemptsLeft\":4,\"resetToken\":\"\"}")
                    : new Reply(200, "{\"status\":\"OK\",\"attemptsLeft\":4,\"resetToken\":\"reset-1\"}");
            case "/auth/reset/finish" -> new Reply(200, "");
            default -> new Reply(404, "");
        }); ApiBookService api = server.client()) {
            String challenge = await(api.requestPasswordReset(" tester@example.com "));
            assertEquals("challenge-1", challenge);
            var wrong = await(api.verifyPasswordReset(challenge, "000000"));
            assertEquals("WRONG", wrong.status()); assertEquals(4, wrong.attemptsLeft()); assertEquals("", wrong.resetToken());
            var verified = await(api.verifyPasswordReset(challenge, "123456"));
            await(api.finishPasswordReset(challenge, verified.resetToken(), "new-password-123"));
            assertEquals(4, server.calls.size());
            assertTrue(server.calls.stream().allMatch(c -> c.authorization == null && c.method.equals("POST")));
            assertEquals("tester@example.com", json.readTree(server.calls.get(0).body).path("email").asText());
            var verifyBody = json.readTree(server.calls.get(2).body);
            assertEquals("challenge-1", verifyBody.path("challenge").asText());
            assertEquals("123456", verifyBody.path("code").asText());
            var finishBody = json.readTree(server.calls.get(3).body);
            assertEquals("challenge-1", finishBody.path("challenge").asText());
            assertEquals("reset-1", finishBody.path("resetToken").asText());
            assertEquals("new-password-123", finishBody.path("newPassword").asText());
            assertThrows(ExecutionException.class, () -> await(api.refresh()));
        }
    }

    @Test void recoveryRejectsSuccessWithoutATokenAndDoesNotRetryFailedRequests() throws Exception {
        try (Server server = new Server(call -> call.path.equals("/auth/reset/verify")
                ? new Reply(200, "{\"status\":\"OK\",\"attemptsLeft\":5}")
                : new Reply(503, "{\"message\":\"SMTP PRIVATE SECRET\"}")); ApiBookService api = server.client()) {
            var failure = assertThrows(ExecutionException.class, () -> await(api.requestPasswordReset("tester@example.com")));
            assertFalse(failure.getCause().getMessage().contains("SECRET"));
            assertThrows(ExecutionException.class, () -> await(api.verifyPasswordReset("challenge", "123456")));
            assertEquals(2, server.calls.size());
        }
    }

    @Test void logoutDuringSignInDiscardsAndRevokesLateSession() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        try (Server server = new Server(call -> {
            if (call.path.equals("/auth/login")) { entered.countDown(); release.await(5, TimeUnit.SECONDS); return new Reply(200, LOGIN); }
            return new Reply(200, "");
        }); ApiBookService api = server.client()) {
            var pending = api.signIn("tester", "password");
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            api.signOut(); release.countDown();
            assertThrows(ExecutionException.class, () -> await(pending));
            assertThrows(ExecutionException.class, () -> await(api.refresh()));
            assertTrue(server.calls.stream().anyMatch(c -> c.path.equals("/auth/logout") && "Bearer test-token".equals(c.authorization)));
        } finally { release.countDown(); }
    }
}
