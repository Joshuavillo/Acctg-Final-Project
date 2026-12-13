package com.balansync.api;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminService {
    public record User(long id,String fullName,String username,String email,String createdAt,
                       String role,boolean suspended,long sessions,long entries) { }
    public record Event(long id,String occurredAt,String actor,String target,String action,String outcome,String detail) { }
    public record Page<T>(List<T> items,long total,int page,int pageSize) { }
    private final JdbcTemplate db;
    private final AuthService auth;
    private final AuditService audit;
    AdminService(JdbcTemplate db,AuthService auth,AuditService audit) { this.db=db;this.auth=auth;this.audit=audit; }
    void requireAdmin(long actor) {
        if(!auth.isAdmin(actor)) throw new ApiErrors.Failure(403,"Administrator access is required.");
    }
    public Map<String,Object> overview(long actor) {
        requireAdmin(actor);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("users",count("SELECT COUNT(*) FROM users"));
        result.put("suspended",count("SELECT COUNT(*) FROM users u JOIN api_user_access a ON a.user_id=u.id WHERE a.suspended=TRUE"));
        result.put("admins",count("SELECT COUNT(*) FROM users u JOIN api_user_access a ON a.user_id=u.id WHERE a.role='ADMIN' AND a.suspended=FALSE"));
        result.put("sessions",count("SELECT COUNT(*) FROM api_sessions WHERE expires_at>?",Timestamp.from(Instant.now())));
        result.put("entries",count("SELECT COUNT(*) FROM accounting_entries"));
        result.put("syncReceipts",count("SELECT COUNT(*) FROM api_sync_receipts"));
        result.put("failures24h",count("SELECT COUNT(*) FROM api_audit_events WHERE outcome='FAILED' AND occurred_at>=?",Timestamp.from(Instant.now().minusSeconds(86400))));
        result.put("newUsers7d",count("SELECT COUNT(*) FROM users WHERE created_at>=?",Timestamp.from(Instant.now().minusSeconds(7*86400))));
        result.put("database","Connected"); result.put("serverTime",Instant.now().toString());
        result.put("recentEvents",logs(actor,"","ALL",0).items().stream().limit(8).toList());
        return result;
    }
    private long count(String sql,Object... args) { return Objects.requireNonNull(db.queryForObject(sql,Long.class,args)); }
    private void validate(String search,int page) {
        if(search==null || search.length()>100 || page<0 || page>100000) throw ApiErrors.bad("Invalid search or page.");
    }
    public Page<User> users(long actor,String search,String status,int page) {
        requireAdmin(actor); validate(search,page);
        if(!List.of("ALL","ACTIVE","SUSPENDED","ADMIN").contains(status)) throw ApiErrors.bad("Invalid user filter.");
        String from=" FROM users u LEFT JOIN api_user_access a ON a.user_id=u.id";
        String where=" WHERE (LOWER(u.username) LIKE ? OR LOWER(u.full_name) LIKE ? OR LOWER(u.email) LIKE ?)";
        where+=switch(status) { case "ACTIVE"->" AND COALESCE(a.suspended,FALSE)=FALSE"; case "SUSPENDED"->" AND a.suspended=TRUE"; case "ADMIN"->" AND a.role='ADMIN'"; default->""; };
        String term="%"+search.trim().toLowerCase(Locale.ROOT)+"%";
        long total=count("SELECT COUNT(*)"+from+where,term,term,term);
        var items=db.query("SELECT u.id,u.full_name,u.username,u.email,u.created_at,COALESCE(a.role,'USER') AS role,COALESCE(a.suspended,FALSE) AS suspended,"
            +"(SELECT COUNT(*) FROM api_sessions s WHERE s.user_id=u.id AND s.expires_at>?) AS sessions,"
            +"(SELECT COUNT(*) FROM accounting_entries e WHERE e.user_id=u.id) AS entries"+from+where+" ORDER BY u.id DESC LIMIT 50 OFFSET ?",
            (r,n)->new User(r.getLong("id"),r.getString("full_name"),r.getString("username"),r.getString("email"),r.getTimestamp("created_at").toInstant().toString(),r.getString("role"),r.getBoolean("suspended"),r.getLong("sessions"),r.getLong("entries")),
            Timestamp.from(Instant.now()),term,term,term,page*50);
        return new Page<>(items,total,page,50);
    }
    public Page<Event> logs(long actor,String search,String outcome,int page) {
        requireAdmin(actor); validate(search,page);
        if(!List.of("ALL","SUCCESS","FAILED").contains(outcome)) throw ApiErrors.bad("Invalid outcome filter.");
        String from=" FROM api_audit_events e LEFT JOIN users u ON u.id=e.actor_id LEFT JOIN users t ON t.id=e.target_id";
        String where=" WHERE (LOWER(e.action) LIKE ? OR LOWER(COALESCE(u.username,'')) LIKE ? OR LOWER(COALESCE(t.username,'')) LIKE ?)";
        if(!outcome.equals("ALL")) where+=" AND e.outcome='"+outcome+"'";
        String term="%"+search.trim().toLowerCase(Locale.ROOT)+"%";
        long total=count("SELECT COUNT(*)"+from+where,term,term,term);
        var items=db.query("SELECT e.*,u.username AS actor_name,t.username AS target_name"+from+where+" ORDER BY e.id DESC LIMIT 50 OFFSET ?",
            (r,n)->new Event(r.getLong("id"),r.getTimestamp("occurred_at").toInstant().toString(),
                display(r.getString("actor_name"),r.getObject("actor_id")),display(r.getString("target_name"),r.getObject("target_id")),
                r.getString("action"),r.getString("outcome"),r.getString("detail")),term,term,term,page*50);
        return new Page<>(items,total,page,50);
    }
    private static String display(String name,Object id) { return name!=null?name:id==null?"—":"User #"+id; }
    private void lockTarget(long actor,long target) {
        if(actor==target) throw ApiErrors.bad("You cannot change your own administrative access or sessions here.");
        // Lock in a consistent order; normal book writes also lock the owner row.
        var ids=db.query("SELECT id FROM users WHERE id IN (?,?) ORDER BY id FOR UPDATE",(r,n)->r.getLong(1),actor,target);
        requireAdmin(actor);
        if(!ids.contains(target)) throw ApiErrors.missing();
        if(count("SELECT COUNT(*) FROM api_user_access WHERE user_id=? AND role='ADMIN'",target)>0)
            throw ApiErrors.bad("Administrator accounts are protected. Contact the database administrator.");
    }
    @Transactional
    public void access(long actor,long target,boolean suspended,String reason) {
        requireAdmin(actor); lockTarget(actor,target);
        db.update("INSERT INTO api_user_access(user_id,role,suspended) VALUES(?,'USER',?) ON DUPLICATE KEY UPDATE suspended=?",target,suspended,suspended);
        if(suspended) auth.revoke(target);
        audit.record(actor,target,suspended?"USER_SUSPENDED":"USER_ACTIVATED","SUCCESS",reason.trim());
    }
    @Transactional
    public void revoke(long actor,long target,String reason) {
        requireAdmin(actor); lockTarget(actor,target); auth.revoke(target);
        audit.record(actor,target,"SESSIONS_REVOKED","SUCCESS",reason.trim());
    }
}
