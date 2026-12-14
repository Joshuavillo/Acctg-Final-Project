package com.balansync.mobile;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.net.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;

/** HTTPS client with in-memory sessions, bounded responses, and no automatic write retries. */
public final class ApiBookService implements BookService, AutoCloseable {
    public static final String DEFAULT_URL = "https://balansync-api-production.up.railway.app";
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private final String base;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "mobile-api"); t.setDaemon(true); return t;
    });
    private volatile String token;
    private volatile long generation;
    private volatile boolean administrator;
    private volatile JsonNode signedInSession;
    private volatile String signedInRevision;
    String origin() { return base; }
    JsonNode signedInSession() { return signedInSession.deepCopy(); }
    String signedInRevision() { return signedInRevision; }
    @Override public boolean isAdmin() { return administrator; }
    @Override public CompletionStage<JsonNode> admin(String method, String path, JsonNode body) {
        if (!administrator || !path.startsWith("/admin/"))
            return CompletableFuture.failedFuture(new ApiFailure("Administrator access is required.", false, 403));
        return authenticated(bearer -> request(method, path, body, bearer));
    }
    CompletionStage<JsonNode> syncSnapshot() { return authenticated(bearer -> request("GET", "/sync", null, bearer)); }
    CompletionStage<JsonNode> syncOperation(JsonNode operation) { return authenticated(bearer -> request("POST", "/sync", operation, bearer)); }

    public ApiBookService(String url) { this(url, false); }
    // Only package-local tests can enable an unencrypted loopback endpoint.
    ApiBookService(String url, boolean localTest) {
        URI uri = URI.create(url);
        boolean loopback = localTest && "http".equals(uri.getScheme())
                && Set.of("localhost", "127.0.0.1", "[::1]").contains(uri.getHost());
        if ((!"https".equals(uri.getScheme()) && !loopback) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !(uri.getPath().isEmpty() || uri.getPath().equals("/")))
            throw new IllegalArgumentException("Use an HTTPS API origin without credentials, query, or path.");
        base = url.replaceAll("/+$", "");
    }

    @Override public boolean isDemo() { return false; }

    @Override public CompletionStage<BookSnapshot> signIn(String identifier, String password) {
        final long version;
        synchronized (this) { version = ++generation; token = null; administrator = false; signedInSession = null; }
        return async(() -> {
            checkVersion(version);
            JsonNode response = request("POST", "/auth/login", JSON.createObjectNode()
                    .put("identifier", identifier.strip()).put("password", password), null);
            String next = required(response, "token");
            BookSnapshot snapshot = snapshot(response.path("session"));
            synchronized (this) {
                if (version == generation) { token = next; administrator = response.path("admin").asBoolean(false); signedInSession = response.path("session").deepCopy(); signedInRevision = response.path("syncRevision").asText(); return snapshot; }
            }
            try { request("POST", "/auth/logout", null, next); } catch (IOException ignored) { }
            throw new ApiFailure("Sign-in was cancelled. Please sign in again.", false);
        });
    }

    @Override public CompletionStage<Void> register(String name, String username, String email, String phone, String password) {
        return async(() -> {
            request("POST", "/auth/register", JSON.createObjectNode().put("fullName", name.strip())
                    .put("username", username.strip()).put("email", email.strip()).put("phone", phone.strip())
                    .put("password", password), null);
            return null;
        });
    }

    @Override public CompletionStage<String> requestPasswordReset(String email) {
        return async(() -> required(request("POST", "/auth/reset/request",
                JSON.createObjectNode().put("email", email.strip()), null), "challenge"));
    }

    @Override public CompletionStage<ResetVerification> verifyPasswordReset(String challenge, String code) {
        return async(() -> {
            JsonNode response = request("POST", "/auth/reset/verify", JSON.createObjectNode()
                    .put("challenge", challenge).put("code", code.strip()), null);
            String status = required(response, "status");
            if (!Set.of("OK", "WRONG", "EXPIRED", "LOCKED", "NO_CODE").contains(status))
                throw new IOException("Invalid verification status");
            return new ResetVerification(status, response.path("attemptsLeft").asInt(),
                    status.equals("OK") ? required(response, "resetToken") : "");
        });
    }

    @Override public CompletionStage<Void> finishPasswordReset(String challenge, String resetToken, String newPassword) {
        return async(() -> {
            request("POST", "/auth/reset/finish", JSON.createObjectNode().put("challenge", challenge)
                    .put("resetToken", resetToken).put("newPassword", newPassword), null);
            return null;
        });
    }

    @Override public CompletionStage<BookSnapshot> refresh() {
        return authenticated(bearer -> snapshot(request("GET", "/me", null, bearer)));
    }

    @Override public CompletionStage<BookSnapshot.Entry> save(BookSnapshot.Entry entry, boolean existing) {
        return authenticated(bearer -> {
            ObjectNode body = JSON.createObjectNode().put("date", entry.date().toString())
                    .put("entryNumber", entry.number()).put("description", entry.description())
                    .put("debitAccount", entry.debitAccount()).put("creditAccount", entry.creditAccount())
                    .put("amount", entry.amount());
            JsonNode saved;
            if (existing) saved = request("PUT", "/entries/" + entryId(entry), body, bearer);
            else {
                ObjectNode batch = JSON.createObjectNode(); batch.putArray("entries").add(body);
                saved = request("POST", "/entries", batch, bearer).path(0);
            }
            return entry(saved);
        });
    }

    @Override public CompletionStage<Void> delete(BookSnapshot.Entry entry) {
        return authenticated(bearer -> { request("DELETE", "/entries/" + entryId(entry), null, bearer); return null; });
    }

    private static long entryId(BookSnapshot.Entry entry) {
        if (!entry.number().matches("(?:JE|AJ)-[0-9]+")) throw new IllegalArgumentException("Invalid entry number.");
        return Long.parseLong(entry.number().substring(3));
    }

    @Override public void signOut() {
        String previous;
        synchronized (this) { previous = token; token = null; administrator = false; signedInSession = null; ++generation; }
        if (previous != null && !worker.isShutdown()) async(() -> {
            try { request("POST", "/auth/logout", null, previous); } catch (IOException ignored) { }
            return null;
        });
    }

    @Override public void close() { signOut(); worker.shutdown(); }

    private <T> CompletionStage<T> authenticated(Authenticated<T> operation) {
        long version = generation; String bearer = token;
        return async(() -> {
            checkVersion(version);
            if (bearer == null) throw new ApiFailure("Please sign in again.", true);
            try {
                T result = operation.run(bearer); checkVersion(version); return result;
            } catch (ApiFailure failure) {
                synchronized (this) {
                    if (version == generation) {
                        if (failure.status() == 403) administrator = false;
                        if (failure.expired()) { token = null; administrator = false; signedInSession = null; ++generation; }
                    }
                }
                throw failure;
            }
        });
    }

    private void checkVersion(long version) throws ApiFailure {
        if (version != generation) throw new ApiFailure("Session changed. Please sign in again.", true);
    }

    private <T> CompletionStage<T> async(Work<T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try { return work.run(); }
            catch (ApiFailure e) { throw new CompletionException(e); }
            catch (Exception e) {
                throw new CompletionException(new ApiFailure(
                    "Could not contact the server. Check your connection and try again.", false, e instanceof IOException ? 0 : -1));
            }
        }, worker);
    }

    private JsonNode request(String method, String path, JsonNode body, String bearer) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) URI.create(base + path).toURL().openConnection();
        try {
            connection.setInstanceFollowRedirects(false); connection.setRequestMethod(method);
            connection.setConnectTimeout(30_000); connection.setReadTimeout(120_000);
            connection.setRequestProperty("Accept", "application/json");
            if (bearer != null) connection.setRequestProperty("Authorization", "Bearer " + bearer);
            if (body != null) {
                byte[] bytes = JSON.writeValueAsBytes(body);
                connection.setDoOutput(true); connection.setFixedLengthStreamingMode(bytes.length);
                connection.setRequestProperty("Content-Type", "application/json");
                try (OutputStream output = connection.getOutputStream()) { output.write(bytes); }
            }
            int status = connection.getResponseCode();
            if (status == 401) throw new ApiFailure("Your session expired or the login details were incorrect. Please sign in again.", true, 401);
            if (status >= 300 && status < 400) throw new ApiFailure("The server redirected this request. Please check the app's API address.", false);
            InputStream source = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            byte[] bytes;
            if (source == null) bytes = new byte[0];
            else try (InputStream input = source) {
                bytes = input.readNBytes(8 * 1024 * 1024 + 1);
                if (bytes.length > 8 * 1024 * 1024) throw new IOException("Response limit exceeded");
            }
            if (status >= 400) {
                String message = status == 403 ? "Access is no longer available. Sign in online to check your account."
                        : status == 429 ? "Too many attempts. Please wait a few minutes."
                        : status >= 500 ? "The server is unavailable. Please try again shortly."
                        : "The request could not be completed. Check your details and refresh your books.";
                if (status == 400 || status == 409) {
                    try { String detail = JSON.readTree(bytes).path("message").asText();
                        if (!detail.isBlank() && detail.length() <= 300) message = detail;
                    } catch (Exception ignored) { }
                }
                throw new ApiFailure(message, false, status);
            }
            return bytes.length == 0 ? JSON.nullNode() : JSON.readTree(bytes);
        } finally { connection.disconnect(); }
    }

    private static String required(JsonNode node, String field) throws IOException {
        if (!node.path(field).isTextual() || node.path(field).asText().isBlank()) throw new IOException("Invalid response field");
        return node.path(field).asText();
    }

    private static BookSnapshot.Entry entry(JsonNode node) throws IOException {
        if (!node.path("amount").isNumber()) throw new IOException("Invalid amount");
        return new BookSnapshot.Entry(required(node, "entryNumber"), LocalDate.parse(required(node, "date")),
                required(node, "description"), required(node, "debitAccount"), required(node, "creditAccount"), node.path("amount").decimalValue());
    }

    static BookSnapshot snapshot(JsonNode node) throws IOException {
        if (!node.path("entries").isArray() || !node.path("accounts").isArray()) throw new IOException("Invalid book response");
        List<BookSnapshot.Entry> entries = new ArrayList<>();
        for (JsonNode item : node.path("entries")) entries.add(entry(item));
        entries.sort(Comparator.comparing(BookSnapshot.Entry::date).reversed().thenComparing(BookSnapshot.Entry::number, Comparator.reverseOrder()));
        List<BookSnapshot.Account> accounts = new ArrayList<>();
        for (JsonNode item : node.path("accounts")) accounts.add(new BookSnapshot.Account(required(item, "number"),
                required(item, "name"), required(item, "type"), required(item, "normalBalance"), item.path("active").asBoolean()));
        return new BookSnapshot(required(node, "fullName"), entries, accounts);
    }

    @FunctionalInterface private interface Work<T> { T run() throws Exception; }
    @FunctionalInterface private interface Authenticated<T> { T run(String bearer) throws Exception; }
    public static final class ApiFailure extends IOException {
        private final boolean expired;
        private final int status;
        ApiFailure(String message, boolean expired) { this(message, expired, -1); }
        ApiFailure(String message, boolean expired, int status) { super(message); this.expired = expired; this.status = status; }
        public boolean expired() { return expired; }
        public int status() { return status; }
        public boolean unavailable() { return status == 0 || status >= 500; }
    }
}
