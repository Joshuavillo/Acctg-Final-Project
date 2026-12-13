package com.balansync.api;

import static com.balansync.api.Models.*;
import java.util.*;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
class ApiController {
    private final BookService books; private final AuthService auth; private final ResetService resets; private final RateLimits limits;
    ApiController(BookService books,AuthService auth,ResetService resets,RateLimits limits) { this.books=books;this.auth=auth;this.resets=resets;this.limits=limits; }
    private long owner(Authentication auth) { return (Long)auth.getPrincipal(); }
    @GetMapping("/health") Map<String,String> health() { return Map.of("status","ok"); }
    @PostMapping("/auth/register") @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    void register(@Valid @RequestBody Registration r) { limits.check("register",r.email());books.register(r); }
    @PostMapping("/auth/login") LoginResult login(@Valid @RequestBody Login r,jakarta.servlet.http.HttpServletRequest request) {
        limits.check("login",r.identifier()); LoginResult result=books.login(r);
        request.setAttribute("balansync.audit.actor",result.session().userId()); return result;
    }
    @PostMapping("/auth/logout") void logout(@RequestHeader("Authorization") String header) { auth.logout(header.substring(7)); }
    @GetMapping("/me") Session me(Authentication a) { return books.session(owner(a)); }
    @PutMapping("/me") void profile(Authentication a,@Valid @RequestBody Profile p) { books.profile(owner(a),p); }
    @PutMapping("/me/password") Map<String,String> password(Authentication a,@Valid @RequestBody PasswordChange p) {
        limits.check("password",Long.toString(owner(a)));return Map.of("token",books.changePassword(owner(a),p));
    }
    @DeleteMapping("/me") void delete(Authentication a,@Valid @RequestBody Password p) { books.deleteUser(owner(a),p.password()); }
    @GetMapping("/accounts") List<Account> accounts(Authentication a) { return books.accounts(owner(a)); }
    @PostMapping("/accounts") Map<String,String> addAccount(Authentication a,@Valid @RequestBody Account r) { return books.addAccount(owner(a),r); }
    @PutMapping("/accounts/{number}") Map<String,String> updateAccount(Authentication a,@PathVariable String number,@Valid @RequestBody Account r) { return books.updateAccount(owner(a),number,r); }
    @GetMapping("/entries") List<Entry> entries(Authentication a) { return books.entries(owner(a)); }
    @PostMapping("/entries") List<Entry> save(Authentication a,@Valid @RequestBody Batch r) { return books.save(owner(a),r.entries()); }
    @PutMapping("/entries/{id}") Entry update(Authentication a,@PathVariable long id,@Valid @RequestBody Entry r) { return books.update(owner(a),id,r); }
    @DeleteMapping("/entries/{id}") void deleteEntry(Authentication a,@PathVariable long id) { books.deleteEntry(owner(a),id); }
    @GetMapping("/settings") Map<String,String> settings(Authentication a) { return books.settings(owner(a)); }
    @PutMapping("/settings") void settings(Authentication a,@RequestBody Map<String,String> r) { books.saveSettings(owner(a),r); }
    @PostMapping("/auth/reset/request") Map<String,String> requestReset(@Valid @RequestBody ResetRequest r) {
        limits.check("reset",r.email());return Map.of("challenge",resets.request(r.email()),"message","A verification email has been sent. Check your inbox and spam folder.");
    }
    @PostMapping("/auth/reset/verify") ResetResult verifyReset(@Valid @RequestBody ResetVerify r) { limits.check("verify",r.challenge());return resets.verify(r); }
    @PostMapping("/auth/reset/finish") void finishReset(@Valid @RequestBody ResetFinish r) { limits.check("finish",r.challenge());resets.finish(r); }
}
