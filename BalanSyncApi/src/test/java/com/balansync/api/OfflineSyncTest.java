package com.balansync.api;

import static com.balansync.api.Models.*;
import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:offline_sync;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa","spring.datasource.password=","spring.datasource.driver-class-name=org.h2.Driver",
    "spring.sql.init.mode=always","logging.level.org.springframework=WARN"})
class OfflineSyncTest {
    @Autowired SyncService sync;
    @Autowired BookService books;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    private long owner() {
        String name="sync_"+UUID.randomUUID().toString().replace("-","");
        books.register(new Registration("Offline tester",name,name+"@example.invalid","","Password123!"));
        return books.login(new Login(name,"Password123!")).session().userId();
    }
    private Entry entry(String debit) {
        return new Entry(LocalDate.of(2026,12,10),"JE--1","Offline investment",debit,"Owner's Capital",new BigDecimal("123.45"));
    }
    private SyncService.Operation create(long owner) {
        return new SyncService.Operation(UUID.randomUUID(),sync.snapshot(owner).revision(),"POST","/entries",json.valueToTree(new Batch(List.of(entry("Cash")))));
    }
    @Test void retryAfterLostResponseReturnsSameReceiptWithoutPostingTwice() {
        long owner=owner(); var request=create(owner);
        var first=sync.apply(owner,request);
        assertEquals(first,sync.apply(owner,request));
        assertEquals(1,books.entries(owner).size());
        assertEquals(first.revision(),sync.snapshot(owner).revision());
        var changed=new SyncService.Operation(request.id(),request.revision(),"PUT","/settings",json.valueToTree(Map.of("theme","dark")));
        assertEquals(409,assertThrows(ApiErrors.Failure.class,()->sync.apply(owner,changed)).status);
    }
    @Test void staleOfflineWriteNeverOverwritesAnotherDevicesChange() {
        long owner=owner(); var request=create(owner);
        books.saveSettings(owner,Map.of("companyName","Changed elsewhere"));
        assertEquals(409,assertThrows(ApiErrors.Failure.class,()->sync.apply(owner,request)).status);
        assertTrue(books.entries(owner).isEmpty());
        assertEquals("Changed elsewhere",books.settings(owner).get("companyName"));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM api_sync_receipts WHERE user_id=?",Integer.class,owner));
    }
    @Test void batchFailureRollsBackEarlierEntriesAndReceipt() {
        long owner=owner(); var before=sync.snapshot(owner);
        var request=new SyncService.Operation(UUID.randomUUID(),before.revision(),"POST","/entries",
            json.valueToTree(new Batch(List.of(entry("Cash"),entry("Missing account")))));
        assertThrows(ApiErrors.Failure.class,()->sync.apply(owner,request));
        assertEquals(before,sync.snapshot(owner));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM api_sync_receipts WHERE user_id=?",Integer.class,owner));
    }
    @Test void serverValidatesQueuedAmountsAndProtectedSettings() {
        long owner=owner(); var request=create(owner);
        ((com.fasterxml.jackson.databind.node.ObjectNode)request.body().path("entries").get(0)).put("amount",-10);
        assertEquals(400,assertThrows(ApiErrors.Failure.class,()->sync.apply(owner,request)).status);
        var setting=new SyncService.Operation(UUID.randomUUID(),request.revision(),"PUT","/settings",json.valueToTree(Map.of("accountActive.1000","false")));
        assertEquals(400,assertThrows(ApiErrors.Failure.class,()->sync.apply(owner,setting)).status);
        assertTrue(books.entries(owner).isEmpty());
    }
    @Test void receiptAndEntryAccessAreScopedToOwner() {
        long first=owner(), second=owner(); var op=create(first); var receipt=sync.apply(first,op);
        var other=new SyncService.Operation(op.id(),sync.snapshot(second).revision(),op.method(),op.path(),op.body());
        sync.apply(second,other);
        assertEquals(1,books.entries(first).size()); assertEquals(1,books.entries(second).size());
        long id=Long.parseLong(receipt.result().get(0).path("entryNumber").asText().substring(3));
        var remove=new SyncService.Operation(UUID.randomUUID(),sync.snapshot(second).revision(),"DELETE","/entries/"+id,null);
        assertEquals(404,assertThrows(ApiErrors.Failure.class,()->sync.apply(second,remove)).status);
        assertEquals(1,books.entries(first).size());
    }
    @Test void concurrentDuplicateRequestsCommitOnce() throws Exception {
        long owner=owner(); var op=create(owner);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->sync.apply(owner,op)); var b=pool.submit(()->sync.apply(owner,op));
            assertEquals(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS));
        }
        assertEquals(1,books.entries(owner).size());
    }
    @Test void revisionIgnoresPreferenceInsertionOrder() {
        var first=new LinkedHashMap<String,String>(); first.put("Aa","one"); first.put("BB","two");
        var second=new LinkedHashMap<String,String>(); second.put("BB","two"); second.put("Aa","one");
        var a=new Session(1,"User","email","name",LocalDate.now(),first,List.of(),List.of());
        var b=new Session(1,"User","email","name",LocalDate.now(),second,List.of(),List.of());
        assertEquals(SyncService.revision(a),SyncService.revision(b));
    }
}
