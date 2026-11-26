package com.balansync.api;

import static com.balansync.api.Models.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResetService {
    private final JdbcTemplate db; private final AuthService auth; private final BookService books;
    private final JavaMailSender mail; private final String from;
    ResetService(JdbcTemplate db,AuthService auth,BookService books,JavaMailSender mail,@Value("${balansync.mail.from}") String from) {
        this.db=db;this.auth=auth;this.books=books;this.mail=mail;this.from=from;
    }
    @Transactional
    public String request(String email) {
        if(from.isBlank()) throw new ApiErrors.Failure(503,"Email recovery is not configured. Contact the app administrator.");
        String challenge=auth.randomToken();
        var ids=db.query("SELECT id FROM users WHERE email=? FOR UPDATE",(r,n)->r.getLong(1),email.trim());
        if(ids.isEmpty()) return challenge; // Same response shape; never disclose an account's profile.
        long owner=ids.getFirst();
        db.update("DELETE FROM api_password_resets WHERE user_id=?",owner);
        String code=String.format(Locale.ROOT,"%06d",new SecureRandom().nextInt(1000000));
        db.update("INSERT INTO api_password_resets(challenge_hash,user_id,code_hash,expires_at,attempts_left) VALUES(?,?,?,?,5)",
            AuthService.digest(challenge),owner,AuthService.digest(challenge+":"+code),Timestamp.from(Instant.now().plusSeconds(600)));
        SimpleMailMessage message=new SimpleMailMessage(); message.setFrom(from); message.setTo(email.trim());
        message.setSubject("BalanSync password reset"); message.setText("Your BalanSync verification code is "+code+". It expires in 10 minutes. If you did not request this, ignore this email.");
        try { mail.send(message); } catch(org.springframework.mail.MailException e) {
            throw new ApiErrors.Failure(503,"Unable to send the recovery email. Please try again later.");
        }
        return challenge;
    }
    @Transactional
    public ResetResult verify(ResetVerify request) {
        String hash=AuthService.digest(request.challenge());
        var rows=db.queryForList("SELECT * FROM api_password_resets WHERE challenge_hash=? FOR UPDATE",hash);
        if(rows.isEmpty()) return new ResetResult("NO_CODE",0,"");
        var row=rows.getFirst();
        if(((Timestamp)row.get("expires_at")).toInstant().isBefore(Instant.now())) return new ResetResult("EXPIRED",0,"");
        int attempts=((Number)row.get("attempts_left")).intValue();
        if(attempts<=0 || row.get("reset_token_hash")!=null) return new ResetResult("LOCKED",0,"");
        if(!equal((String)row.get("code_hash"),AuthService.digest(request.challenge()+":"+request.code()))) {
            db.update("UPDATE api_password_resets SET attempts_left=attempts_left-1 WHERE challenge_hash=?",hash);
            return new ResetResult(attempts==1?"LOCKED":"WRONG",attempts-1,"");
        }
        String token=auth.randomToken();
        db.update("UPDATE api_password_resets SET reset_token_hash=? WHERE challenge_hash=?",AuthService.digest(token),hash);
        return new ResetResult("OK",attempts,token);
    }
    @Transactional
    public void finish(ResetFinish request) {
        String hash=AuthService.digest(request.challenge());
        // Lock the user before the reset row, matching password-change/deletion lock order.
        var ids=db.query("SELECT user_id FROM api_password_resets WHERE challenge_hash=?",(r,n)->r.getLong(1),hash);
        if(ids.isEmpty()) throw ApiErrors.bad("Request a new verification code.");
        long owner=ids.getFirst(); auth.lockUser(owner);
        var rows=db.queryForList("SELECT * FROM api_password_resets WHERE challenge_hash=? FOR UPDATE",hash);
        if(rows.isEmpty()) throw ApiErrors.bad("Request a new verification code.");
        var row=rows.getFirst();
        if(((Timestamp)row.get("expires_at")).toInstant().isBefore(Instant.now())
            || !equal((String)row.get("reset_token_hash"),AuthService.digest(request.resetToken())))
            throw ApiErrors.bad("Your verification session is invalid or expired.");
        books.setPassword(owner,request.newPassword());
    }
    private static boolean equal(String a,String b) { return a!=null && MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8),b.getBytes(StandardCharsets.UTF_8)); }
}
