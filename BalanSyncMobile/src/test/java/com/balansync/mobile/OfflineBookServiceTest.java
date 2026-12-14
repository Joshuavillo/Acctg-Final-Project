package com.balansync.mobile;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OfflineBookServiceTest {
    @TempDir Path root;
    static final String PASSWORD = "local-test-password-123";
    static final class Server implements AutoCloseable {
        final HttpServer server;
        final ObjectNode session = LocalBookStore.JSON.createObjectNode().put("userId",42).put("fullName","Local Tester")
                .put("username","tester").put("email","tester@example.com");
        final List<JsonNode> requests = new CopyOnWriteArrayList<>();
        final Map<String,JsonNode> receipts = new HashMap<>();
        volatile int loginStatus = 200;
        volatile boolean loseReceipt, conflict;
        int revision, entryId;
        Server() throws Exception {
            session.putArray("entries");
            ArrayNode accounts = session.putArray("accounts");
            accounts.addObject().put("number","100").put("name","Cash").put("type","Asset").put("normalBalance","Debit").put("active",true);
            accounts.addObject().put("number","400").put("name","Revenue").put("type","Revenue").put("normalBalance","Credit").put("active",true);
            server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/", exchange -> {
                int status = 200; JsonNode response = LocalBookStore.JSON.nullNode();
                try {
                    String path = exchange.getRequestURI().getPath();
                    if (path.equals("/auth/login")) {
                        status = loginStatus;
                        response = LocalBookStore.JSON.createObjectNode().put("token","token").put("admin",true).put("syncRevision",rev()).set("session",session.deepCopy());
                    } else if (path.equals("/sync") && exchange.getRequestMethod().equals("GET")) {
                        response = LocalBookStore.JSON.createObjectNode().put("revision",rev()).set("session",session.deepCopy());
                    } else if (path.equals("/sync")) {
                        JsonNode op = LocalBookStore.JSON.readTree(exchange.getRequestBody()); requests.add(op);
                        String key = op.path("id").asText();
                        if (receipts.containsKey(key)) response = receipts.get(key);
                        else if (conflict || !op.path("revision").asText().equals(rev())) {
                            status=409; response=LocalBookStore.JSON.createObjectNode().put("message","Cloud books changed on another device.");
                        } else {
                            JsonNode result = LocalBookStore.JSON.nullNode();
                            String target = op.path("path").asText(); ArrayNode entries = session.withArray("entries");
                            if (target.equals("/entries")) {
                                ObjectNode saved = (ObjectNode)op.path("body").path("entries").path(0).deepCopy();
                                saved.put("entryNumber","JE-" + (++entryId)); entries.add(saved);
                                result = LocalBookStore.JSON.createArrayNode().add(saved);
                            } else {
                                assertEquals("/entries/1", target);
                                if (op.path("method").asText().equals("DELETE")) entries.remove(0);
                                else { result=op.path("body").deepCopy(); entries.set(0,result); }
                            }
                            revision++;
                            response=LocalBookStore.JSON.createObjectNode().put("revision",rev()).set("result",result.deepCopy()); receipts.put(key,response);
                            if (loseReceipt) { loseReceipt=false; status=503; response=LocalBookStore.JSON.nullNode(); }
                        }
                    }
                    byte[] bytes = LocalBookStore.JSON.writeValueAsBytes(response);
                    exchange.sendResponseHeaders(status,bytes.length); exchange.getResponseBody().write(bytes);
                } catch (Throwable error) { exchange.sendResponseHeaders(500,-1); }
                finally { exchange.close(); }
            }); server.start();
        }
        String rev() { return String.format("%064x", revision); }
        ApiBookService api() { return new ApiBookService("http://127.0.0.1:"+server.getAddress().getPort(),true); }
        @Override public void close() { server.stop(0); }
    }
    static <T> T await(CompletionStage<T> stage) throws Exception { return stage.toCompletableFuture().get(15,TimeUnit.SECONDS); }
    static BookSnapshot.Entry draft(String description) {
        return new BookSnapshot.Entry("JE-NEW",LocalDate.of(2026,12,14),description,"Cash","Revenue",new BigDecimal("123.45"));
    }
    @Test void encryptsPersistsAndLogsInOfflineThroughBothAliases() throws Exception {
        try (Server server = new Server(); OfflineBookService local = new OfflineBookService(server.api(),root)) {
            await(local.signIn("tester",PASSWORD)); assertTrue(local.isAdmin());
            var saved=await(local.save(draft("Private local record"),false));
            assertTrue(saved.number().startsWith("JE--")); assertTrue(server.requests.isEmpty());
            local.signOut(); server.loginStatus=503;
            var reopened=await(local.signIn("tester@example.com",PASSWORD));
            assertEquals("Private local record",reopened.entries().get(0).description()); assertFalse(local.isAdmin());
            assertTrue(local.syncStatus().contains("1 pending"));
            try (var files=Files.walk(root)) {
                for (Path file:files.filter(Files::isRegularFile).filter(f -> !f.toString().endsWith(".lock")).toList()) {
                    String bytes=new String(Files.readAllBytes(file),StandardCharsets.ISO_8859_1);
                    assertFalse(bytes.contains("Private local record")); assertFalse(bytes.contains(PASSWORD)); assertFalse(bytes.contains("SQLite format 3"));
                }
            }
            local.signOut();
            assertThrows(ExecutionException.class,()->await(local.signIn("tester","wrong-password")));
            assertEquals(1,await(local.signIn("tester",PASSWORD)).entries().size());
        }
    }
    @Test void explicitAuthenticationRejectionNeverFallsBackToLocalAccount() throws Exception {
        try (Server server=new Server(); OfflineBookService local=new OfflineBookService(server.api(),root)) {
            await(local.signIn("tester",PASSWORD)); local.signOut(); server.loginStatus=401;
            assertThrows(ExecutionException.class,()->await(local.signIn("tester",PASSWORD))); assertFalse(local.isAdmin());
            server.loginStatus=403; assertThrows(ExecutionException.class,()->await(local.signIn("tester",PASSWORD)));
        }
    }
    @Test void syncRemapsLocalEntryIdsForQueuedEditsAndDeletes() throws Exception {
        try (Server server=new Server(); OfflineBookService local=new OfflineBookService(server.api(),root)) {
            await(local.signIn("tester",PASSWORD));
            var created=await(local.save(draft("First"),false));
            var edited=new BookSnapshot.Entry(created.number(),created.date(),"Edited",created.debitAccount(),created.creditAccount(),created.amount());
            await(local.save(edited,true)); await(local.delete(edited)); assertTrue(server.requests.isEmpty());
            assertTrue(await(local.refresh()).entries().isEmpty()); assertEquals(3,server.requests.size());
            assertEquals("/entries/1",server.requests.get(1).path("path").asText());
            assertEquals("Up to date",local.syncStatus());
        }
    }
    @Test void lostAcknowledgementRetriesIdenticalRequestAfterLogoutWithoutDuplicatingEntry() throws Exception {
        try (Server server=new Server(); OfflineBookService local=new OfflineBookService(server.api(),root)) {
            await(local.signIn("tester",PASSWORD)); await(local.save(draft("Once only"),false)); server.loseReceipt=true;
            assertThrows(ExecutionException.class,()->await(local.refresh()));
            local.signOut(); assertEquals(1,await(local.signIn("tester",PASSWORD)).entries().size());
            assertEquals(1,await(local.refresh()).entries().size());
            assertEquals(2,server.requests.size()); assertEquals(server.requests.get(0),server.requests.get(1));
            assertEquals(1,server.session.path("entries").size());
        }
    }
    @Test void conflictPreservesQueuedChangesAndDoesNotSilentlyRebase() throws Exception {
        try (Server server=new Server(); OfflineBookService local=new OfflineBookService(server.api(),root)) {
            await(local.signIn("tester",PASSWORD)); await(local.save(draft("Keep me"),false)); server.conflict=true;
            assertThrows(ExecutionException.class,()->await(local.refresh())); assertTrue(local.syncStatus().startsWith("Conflict"));
            local.signOut(); server.loginStatus=503;
            assertEquals("Keep me",await(local.signIn("tester",PASSWORD)).entries().get(0).description());
            assertTrue(server.session.path("entries").isEmpty());
        }
    }
    @Test void conflictReviewRequiresConfirmationAndKeepsNewCloudEntries() throws Exception {
        try (Server server=new Server(); OfflineBookService local=new OfflineBookService(server.api(),root)) {
            await(local.signIn("tester",PASSWORD)); await(local.save(draft("Local change"),false));
            server.revision++;
            server.session.withArray("entries").addObject().put("entryNumber","JE-77").put("date","2026-12-14")
                    .put("description","Another device").put("debitAccount","Cash").put("creditAccount","Revenue").put("amount",20);
            assertThrows(ExecutionException.class,()->await(local.refresh()));
            var review=await(local.reviewSync()); assertTrue(local.hasSyncConflict());
            assertEquals(1,server.session.path("entries").size());
            assertEquals(2,await(local.resolveSync(review)).entries().size()); assertFalse(local.hasSyncConflict());
            assertEquals(1,server.session.path("entries").size(),"Review must not upload automatically");
            assertEquals(2,await(local.refresh()).entries().size());
        }
    }
}
