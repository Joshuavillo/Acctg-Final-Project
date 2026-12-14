package com.balansync.mobile;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

/** All book writes are local; only refresh (the Sync action) uploads the durable outbox. */
public final class OfflineBookService implements BookService, AutoCloseable {
    private final ApiBookService api;
    private final Path folder;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "mobile-offline-books"); thread.setDaemon(true); return thread;
    });
    private volatile long generation;
    private volatile boolean offline, signedIn;
    private volatile String status = "Sign in to sync";
    private volatile boolean conflict;
    private ObjectNode reviewedCloud;
    private LocalBookStore store;
    private ObjectNode state;

    public OfflineBookService(ApiBookService api, Path root) throws Exception {
        this.api = api; folder = root.resolve(LocalBookStore.hash(api.origin()));
    }
    @Override public boolean isDemo() { return false; }
    @Override public boolean usesLocalStorage() { return true; }
    @Override public boolean isAdmin() { return signedIn && !offline && api.isAdmin(); }
    @Override public String syncStatus() { return status; }
    @Override public boolean hasSyncConflict() { return signedIn && conflict; }
    @Override public CompletionStage<JsonNode> admin(String method, String path, JsonNode body) {
        if (!isAdmin()) return CompletableFuture.failedFuture(new ApiBookService.ApiFailure("Admin access requires an online administrator session.", false, 403));
        return api.admin(method, path, body);
    }
    @Override public CompletionStage<BookSnapshot> signIn(String identifier, String password) {
        long version = ++generation; signedIn = false;
        return submit(() -> {
            release();
            JsonNode online = null; String revision = null;
            try {
                await(api.signIn(identifier, password));
                online = api.signedInSession(); revision = api.signedInRevision();
                if (online.path("userId").asLong() <= 0 || revision == null || !revision.matches("[a-f0-9]{64}"))
                    throw new IllegalArgumentException("The server must be updated before offline books can be enabled.");
                offline = false;
            } catch (ApiBookService.ApiFailure failure) {
                if (!failure.unavailable()) throw failure;
                offline = true; api.signOut();
            }
            check(version);
            Path file = online == null ? LocalBookStore.find(folder, identifier)
                    : LocalBookStore.account(folder, online.path("userId").asLong());
            if (file == null) throw new IllegalArgumentException("Connect to the internet and sign in once to save this account for offline use.");
            char[] chars = password.toCharArray();
            try { store = new LocalBookStore(file, chars); } finally { Arrays.fill(chars, '\0'); }
            try {
                state = store.read();
                if (state == null) {
                    if (online == null) throw new IllegalArgumentException("This account has no saved offline workspace yet.");
                    state = LocalBookStore.JSON.createObjectNode().put("version", 1).put("nextLocalId", -1L);
                    state.putArray("queue");
                }
                if (state.path("version").asInt() != 1 || !state.path("queue").isArray())
                    throw new IllegalArgumentException("Unsupported saved workspace. Your data has been preserved.");
                if (online != null && state.path("queue").isEmpty()) {
                    state.set("base", online.deepCopy()); state.put("revision", revision); store.write(state);
                }
                BookSnapshot snapshot = projected();
                if (online != null) for (String alias : List.of(identifier, online.path("username").asText(), online.path("email").asText()))
                    LocalBookStore.alias(folder, alias, file);
                check(version); signedIn = true; conflict = state.path("conflict").asBoolean(); updateStatus(); return snapshot;
            } catch (Exception failure) { release(); throw failure; }
        }, version);
    }
    @Override public void signOut() {
        ++generation; signedIn = false; conflict = false; status = "Sign in to sync"; api.signOut();
        if (!worker.isShutdown()) worker.execute(() -> { try { release(); } catch (Exception ignored) { } });
    }
    @Override public void close() { signOut(); worker.shutdown(); api.close(); }
    private void release() throws Exception {
        try { if (store != null) store.close(); } finally { store = null; state = null; reviewedCloud = null; }
    }
    @Override public CompletionStage<Void> register(String name, String username, String email, String phone, String password) {
        return api.register(name, username, email, phone, password);
    }
    @Override public CompletionStage<String> requestPasswordReset(String email) { return api.requestPasswordReset(email); }
    @Override public CompletionStage<ResetVerification> verifyPasswordReset(String challenge, String code) { return api.verifyPasswordReset(challenge, code); }
    @Override public CompletionStage<Void> finishPasswordReset(String challenge, String token, String password) { return api.finishPasswordReset(challenge, token, password); }

    @Override public CompletionStage<BookSnapshot.Entry> save(BookSnapshot.Entry entry, boolean existing) {
        long version = generation;
        return submit(() -> {
            requireSignedIn();
            validate(entry);
            ObjectNode next = state.deepCopy();
            String number = existing ? entry.number() : (entry.number().startsWith("AJ-") ? "AJ-" : "JE-") + next.path("nextLocalId").asLong(-1);
            if (!existing) next.put("nextLocalId", next.path("nextLocalId").asLong(-1) - 1);
            ObjectNode body = LocalBookStore.JSON.createObjectNode().put("entryNumber", number).put("date", entry.date().toString())
                    .put("description", entry.description()).put("debitAccount", entry.debitAccount())
                    .put("creditAccount", entry.creditAccount()).put("amount", entry.amount());
            ObjectNode operation = command(existing ? "PUT" : "POST", existing ? "/entries/" + id(number) : "/entries");
            if (existing) operation.set("body", body);
            else operation.putObject("body").putArray("entries").add(body);
            next.withArray("queue").add(operation);
            BookSnapshot result = project(next); store.write(next); state = next; updateStatus();
            return result.entries().stream().filter(e -> e.number().equals(number)).findFirst().orElseThrow();
        }, version);
    }
    @Override public CompletionStage<Void> delete(BookSnapshot.Entry entry) {
        long version = generation;
        return submit(() -> {
            requireSignedIn(); ObjectNode next = state.deepCopy();
            next.withArray("queue").add(command("DELETE", "/entries/" + id(entry.number())));
            project(next); store.write(next); state = next; updateStatus(); return null;
        }, version);
    }
    @Override public CompletionStage<BookSnapshot> refresh() {
        long version = generation;
        return submit(() -> {
            requireSignedIn();
            if (offline) throw new ApiBookService.ApiFailure("Sign in again while online, then press Sync. Your pending changes are saved on this device.", true, 401);
            status = "Syncing...";
            try {
                while (!state.withArray("queue").isEmpty()) {
                    check(version);
                    ObjectNode next = state.deepCopy();
                    ObjectNode op = (ObjectNode)next.withArray("queue").get(0);
                    // Save the exact request before sending. A retry reuses both UUID and revision.
                    if (!op.has("revision")) { op.put("revision", next.path("revision").asText()); store.write(next); state = next; }
                    JsonNode receipt = await(api.syncOperation(op));
                    if (!receipt.path("revision").asText().matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid sync response. Retry Sync to recover the saved receipt.");
                    next = state.deepCopy(); op = (ObjectNode)next.withArray("queue").remove(0);
                    apply((ObjectNode)next.get("base"), op, receipt.get("result"));
                    if (op.path("path").asText().equals("/entries")) {
                        String local = op.path("body").path("entries").path(0).path("entryNumber").asText();
                        String remote = receipt.path("result").path(0).path("entryNumber").asText();
                        if (!remote.matches("(?:JE|AJ)-[0-9]+")) throw new IllegalArgumentException("Invalid sync response. Your queued changes are safe.");
                        for (JsonNode queued : next.withArray("queue")) {
                            ObjectNode pending = (ObjectNode)queued;
                            if (pending.path("path").asText().equals("/entries/" + id(local))) {
                                pending.put("path", "/entries/" + id(remote));
                                if (pending.path("body").isObject()) ((ObjectNode)pending.get("body")).put("entryNumber", remote);
                            }
                        }
                    }
                    next.put("revision", receipt.path("revision").asText());
                    project(next); store.write(next); state = next;
                }
                JsonNode snapshot = await(api.syncSnapshot());
                ApiBookService.snapshot(snapshot.path("session"));
                if (!snapshot.path("revision").asText().matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid sync response.");
                ObjectNode next = state.deepCopy(); next.set("base", snapshot.path("session").deepCopy()); next.put("revision", snapshot.path("revision").asText());
                next.put("conflict", false); store.write(next); state = next; conflict = false; status = "Up to date"; return projected();
            } catch (Exception failure) {
                if (failure instanceof ApiBookService.ApiFailure apiFailure && apiFailure.status() == 409) {
                    ObjectNode next = state.deepCopy(); next.put("conflict", true); store.write(next); state = next; conflict = true;
                }
                status = conflict ? "Conflict - changes saved locally" : "Sync paused - changes saved locally";
                throw failure;
            }
        }, version);
    }
    @Override public CompletionStage<SyncReview> reviewSync() {
        long version = generation;
        return submit(() -> {
            requireSignedIn(); if (!conflict) throw new IllegalArgumentException("There is no sync conflict to review.");
            JsonNode snapshot = await(api.syncSnapshot());
            BookSnapshot cloud = ApiBookService.snapshot(snapshot.path("session"));
            reviewedCloud = (ObjectNode)snapshot.deepCopy();
            return new SyncReview(cloud, projected(), state.withArray("queue").size(), snapshot.path("revision").asText(),
                    LocalBookStore.hash(state.path("queue").toString()));
        }, version);
    }
    @Override public CompletionStage<BookSnapshot> resolveSync(SyncReview review) {
        long version = generation;
        return submit(() -> {
            requireSignedIn();
            if (!conflict || reviewedCloud == null || !review.revision().equals(reviewedCloud.path("revision").asText())
                    || !review.queueHash().equals(LocalBookStore.hash(state.path("queue").toString())))
                throw new IllegalArgumentException("Your books changed during review. Review the conflict again.");
            ObjectNode next = state.deepCopy(); next.set("base", reviewedCloud.path("session").deepCopy()); next.put("revision", review.revision());
            for (JsonNode node : next.withArray("queue")) {
                ObjectNode op = (ObjectNode)node; op.remove("revision"); op.put("id", UUID.randomUUID().toString());
            }
            BookSnapshot result;
            try { result = project(next); }
            catch (Exception invalid) { throw new IllegalArgumentException("A pending entry was deleted in the cloud. Your local changes are preserved; resolve this entry before syncing."); }
            next.put("conflict", false); store.write(next); state = next; conflict = false; reviewedCloud = null; updateStatus(); return result;
        }, version);
    }
    private ObjectNode command(String method, String path) {
        return LocalBookStore.JSON.createObjectNode().put("id", UUID.randomUUID().toString()).put("method", method).put("path", path);
    }
    private void updateStatus() {
        int count = state.withArray("queue").size();
        status = (conflict ? "Conflict" : offline ? "Offline" : count == 0 ? "Up to date" : "Saved locally") + (count == 0 ? "" : " - " + count + " pending");
    }
    private void requireSignedIn() throws Exception {
        if (!signedIn || state == null || store == null) throw new ApiBookService.ApiFailure("Please sign in again.", true);
    }
    private void check(long version) throws Exception {
        if (version != generation) throw new ApiBookService.ApiFailure("Session changed. Please sign in again.", true);
    }
    private BookSnapshot projected() throws Exception { return project(state); }
    static BookSnapshot project(ObjectNode state) throws Exception {
        ObjectNode session = ((ObjectNode)state.get("base")).deepCopy();
        for (JsonNode operation : state.withArray("queue")) apply(session, (ObjectNode)operation, null);
        return ApiBookService.snapshot(session);
    }
    private static void apply(ObjectNode session, ObjectNode operation, JsonNode confirmed) {
        ArrayNode entries = (ArrayNode)session.get("entries");
        String path = operation.path("path").asText();
        if (path.equals("/entries")) {
            JsonNode added = confirmed == null ? operation.path("body").path("entries") : confirmed;
            if (!added.isArray() || added.isEmpty()) throw new IllegalArgumentException("Invalid saved entry.");
            for (JsonNode entry : added) entries.add(entry.deepCopy());
        } else {
            long target = Long.parseLong(path.substring("/entries/".length()));
            for (int i = 0; i < entries.size(); i++) if (id(entries.get(i).path("entryNumber").asText()) == target) {
                if (operation.path("method").asText().equals("DELETE")) entries.remove(i);
                else entries.set(i, (confirmed == null ? operation.get("body") : confirmed).deepCopy());
                return;
            }
            throw new IllegalArgumentException("This entry is no longer in your saved books.");
        }
    }
    private static long id(String number) {
        if (!number.matches("(?:JE|AJ)--?[0-9]+")) throw new IllegalArgumentException("Invalid entry number.");
        return Long.parseLong(number.substring(3));
    }
    private void validate(BookSnapshot.Entry entry) throws Exception {
        if (entry.date() == null || entry.description() == null || entry.description().isBlank() || entry.description().length() > 500
                || entry.amount() == null || entry.amount().signum() <= 0 || entry.amount().scale() > 2
                || entry.amount().compareTo(new java.math.BigDecimal("9999999999999999.99")) > 0
                || Objects.equals(entry.debitAccount(), entry.creditAccount())) throw new IllegalArgumentException("Check the entry details and amount.");
        Set<String> names = new HashSet<>(); projected().accounts().forEach(a -> names.add(a.name()));
        if (!names.contains(entry.debitAccount()) || !names.contains(entry.creditAccount())) throw new IllegalArgumentException("Choose accounts from your saved chart of accounts.");
    }
    private <T> CompletionStage<T> submit(Work<T> work, long version) {
        return CompletableFuture.supplyAsync(() -> {
            try { check(version); T result = work.run(); check(version); return result; }
            catch (Exception failure) { throw new CompletionException(failure); }
        }, worker);
    }
    private static <T> T await(CompletionStage<T> work) throws Exception {
        try { return work.toCompletableFuture().get(); }
        catch (ExecutionException error) { if (error.getCause() instanceof Exception e) throw e; throw error; }
    }
    @FunctionalInterface private interface Work<T> { T run() throws Exception; }
}
