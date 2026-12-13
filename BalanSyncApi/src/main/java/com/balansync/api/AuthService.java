package com.balansync.api;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private final JdbcTemplate db;
    private final SecureRandom random = new SecureRandom();
    AuthService(JdbcTemplate db) { this.db = db; }
    static String digest(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
    String randomToken() { byte[] b = new byte[32]; random.nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    long authenticate(String token) {
        if (token == null || token.length() != 43) throw ApiErrors.unauthorized();
        var ids = db.query("SELECT s.user_id FROM api_sessions s JOIN users u ON u.id=s.user_id LEFT JOIN api_user_access a ON a.user_id=u.id WHERE s.token_hash=? AND s.expires_at>? AND COALESCE(a.suspended,FALSE)=FALSE",
            (r,n)->r.getLong(1), digest(token), Timestamp.from(Instant.now()));
        if (ids.isEmpty()) throw ApiErrors.unauthorized();
        return ids.getFirst();
    }
    @Transactional
    public long login(Models.Login login) {
        var rows = db.queryForList("SELECT id,password_hash,password_salt FROM users WHERE username=? OR email=? FOR UPDATE",
            login.identifier().trim(), login.identifier().trim());
        if (rows.size() != 1 || !verify(login.password(), rows.getFirst()))
            throw new ApiErrors.Failure(401, "The username/email or password is incorrect.");
        long owner=((Number)rows.getFirst().get("id")).longValue();
        checkActive(owner);
        return owner;
    }
    boolean isAdmin(long owner) {
        return Boolean.TRUE.equals(db.queryForObject("SELECT COUNT(*)>0 FROM api_user_access WHERE user_id=? AND role='ADMIN' AND suspended=FALSE",Boolean.class,owner));
    }
    private void checkActive(long owner) {
        if(Boolean.TRUE.equals(db.queryForObject("SELECT COUNT(*)>0 FROM api_user_access WHERE user_id=? AND suspended=TRUE",Boolean.class,owner)))
            throw new ApiErrors.Failure(403,"This account is suspended. Contact your administrator.");
    }
    String issue(long owner) {
        String token = randomToken();
        db.update("INSERT INTO api_sessions(token_hash,user_id,expires_at) VALUES(?,?,?)", digest(token), owner,
            Timestamp.from(Instant.now().plusSeconds(12*3600)));
        return token;
    }
    void logout(String token) { db.update("DELETE FROM api_sessions WHERE token_hash=?", digest(token)); }
    void revoke(long owner) { db.update("DELETE FROM api_sessions WHERE user_id=?", owner); }
    void lockUser(long owner) {
        if (db.query("SELECT id FROM users WHERE id=? FOR UPDATE", (r,n)->r.getLong(1), owner).isEmpty()) throw ApiErrors.unauthorized();
        checkActive(owner);
    }
    void checkPassword(long owner, String password) {
        var rows = db.queryForList("SELECT password_hash,password_salt FROM users WHERE id=? FOR UPDATE", owner);
        if (rows.isEmpty() || !verify(password, rows.getFirst())) throw ApiErrors.bad("Your current password is incorrect.");
    }
    static boolean verify(String password, Map<String,Object> row) {
        char[] chars = password.toCharArray();
        try { return PasswordHasher.verify(chars, (String)row.get("password_hash"), (String)row.get("password_salt")); }
        catch (GeneralSecurityException e) { throw new IllegalStateException("Password verification unavailable", e); }
        finally { Arrays.fill(chars, '\0'); }
    }
    static PasswordHasher.Credentials hashPassword(String password) {
        char[] chars = password.toCharArray();
        try { return PasswordHasher.hash(chars); }
        catch (GeneralSecurityException e) { throw new IllegalStateException("Password hashing unavailable", e); }
        finally { Arrays.fill(chars, '\0'); }
    }
    @Scheduled(fixedDelay=3600000, initialDelay=3600000)
    public void cleanup() {
        Timestamp now = Timestamp.from(Instant.now());
        db.update("DELETE FROM api_sessions WHERE expires_at<?", now);
        db.update("DELETE FROM api_password_resets WHERE expires_at<?", now);
    }
}
