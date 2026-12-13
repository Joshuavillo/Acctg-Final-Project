package com.balansync.api;

import static com.balansync.api.Models.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.validation.Validator;
import jakarta.validation.constraints.*;
import java.security.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Serializes offline writes with all existing writers using the user's row lock. */
@Service
public class SyncService {
    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule())
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    public record Operation(@NotNull UUID id, @Pattern(regexp="[a-f0-9]{64}") @NotNull String revision,
        @NotBlank String method, @NotBlank @Size(max=100) String path, JsonNode body) { }
    public record Snapshot(Session session, String revision) { }
    public record Receipt(JsonNode result, String revision) { }
    private final BookService books;
    private final AuthService auth;
    private final JdbcTemplate db;
    private final Validator validator;
    SyncService(BookService books, AuthService auth, JdbcTemplate db, Validator validator) {
        this.books=books; this.auth=auth; this.db=db; this.validator=validator;
    }
    static String revision(Session session) { return digest(JSON.valueToTree(session)); }
    private static Object canonical(JsonNode node) {
        if(node.isObject()) {
            Map<String,Object> sorted=new TreeMap<>(); node.fields().forEachRemaining(e->sorted.put(e.getKey(),canonical(e.getValue()))); return sorted;
        }
        if(node.isArray()) { List<Object> items=new ArrayList<>(); node.forEach(item->items.add(canonical(item))); return items; }
        return node;
    }
    private static String digest(Object value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(canonical(JSON.valueToTree(value))))); }
        catch (Exception ex) { throw new IllegalStateException("Cannot calculate workspace revision", ex); }
    }
    @Transactional
    public Snapshot snapshot(long owner) {
        Session session=books.session(owner);
        return new Snapshot(session, revision(session));
    }
    private <T> T validated(JsonNode node, Class<T> type) {
        try {
            T value=JSON.treeToValue(node,type);
            if(value==null || !validator.validate(value).isEmpty()) throw ApiErrors.bad("Check the queued values before syncing.");
            return value;
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) { throw ApiErrors.bad("Invalid queued change."); }
    }
    @Transactional
    public Receipt apply(long owner, Operation op) {
        auth.lockUser(owner);
        String hash=digest(op);
        var receipts=db.query("SELECT request_hash,response_json FROM api_sync_receipts WHERE user_id=? AND operation_id=?",
            (r,n)->new String[]{r.getString(1),r.getString(2)},owner,op.id().toString());
        if(!receipts.isEmpty()) {
            if(!receipts.getFirst()[0].equals(hash)) throw new ApiErrors.Failure(409,"A sync identifier was reused with different data.");
            try { return JSON.readValue(receipts.getFirst()[1],Receipt.class); }
            catch(Exception ex) { throw new IllegalStateException("Unreadable sync receipt",ex); }
        }
        if(!snapshot(owner).revision().equals(op.revision()))
            throw new ApiErrors.Failure(409,"The online workspace changed on another device. Local changes are safe; sync is paused for review.");
        Object result;
        String path=op.path(), method=op.method();
        if(path.equals("/entries") && method.equals("POST")) result=books.save(owner,validated(op.body(),Batch.class).entries());
        else if(path.matches("/entries/[1-9][0-9]*") && method.equals("PUT"))
            result=books.update(owner,Long.parseLong(path.substring(9)),validated(op.body(),Entry.class));
        else if(path.matches("/entries/[1-9][0-9]*") && method.equals("DELETE")) {
            books.deleteEntry(owner,Long.parseLong(path.substring(9))); result=null;
        } else if(path.equals("/accounts") && method.equals("POST")) result=books.addAccount(owner,validated(op.body(),Account.class));
        else if(path.matches("/accounts/[A-Za-z0-9-]{1,30}") && method.equals("PUT"))
            result=books.updateAccount(owner,path.substring(10),validated(op.body(),Account.class));
        else if(path.equals("/settings") && method.equals("PUT")) {
            Map<String,String> settings=new HashMap<>();
            if(op.body()==null || !op.body().isObject()) throw ApiErrors.bad("Invalid settings.");
            op.body().fields().forEachRemaining(e->{
                if(!e.getValue().isTextual()) throw ApiErrors.bad("Invalid settings.");
                settings.put(e.getKey(),e.getValue().asText());
            });
            books.saveSettings(owner,settings); result=null;
        } else throw ApiErrors.bad("This action requires an online session.");
        Receipt receipt=new Receipt(JSON.valueToTree(result),snapshot(owner).revision());
        try {
            db.update("INSERT INTO api_sync_receipts(user_id,operation_id,request_hash,response_json) VALUES(?,?,?,?)",
                owner,op.id().toString(),hash,JSON.writeValueAsString(receipt));
        } catch(com.fasterxml.jackson.core.JsonProcessingException ex) { throw new IllegalStateException(ex); }
        return receipt;
    }
}
