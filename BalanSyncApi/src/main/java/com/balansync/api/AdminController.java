package com.balansync.api;

import java.util.Map;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin")
class AdminController {
    record AccessChange(boolean suspended,@NotBlank @Size(max=400) String reason) { }
    record Reason(@NotBlank @Size(max=400) String reason) { }
    private final AdminService admin;
    private final AuthService auth;
    AdminController(AdminService admin,AuthService auth) { this.admin=admin;this.auth=auth; }
    private long owner(Authentication a) { return (Long)a.getPrincipal(); }
    @GetMapping("/access") Map<String,Boolean> access(Authentication a) { return Map.of("admin",auth.isAdmin(owner(a))); }
    @GetMapping("/overview") Map<String,Object> overview(Authentication a) { return admin.overview(owner(a)); }
    @GetMapping("/users") AdminService.Page<AdminService.User> users(Authentication a,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="ALL") String status,@RequestParam(defaultValue="0") int page) {
        return admin.users(owner(a),search,status,page);
    }
    @GetMapping("/logs") AdminService.Page<AdminService.Event> logs(Authentication a,
            @RequestParam(defaultValue="") String search,@RequestParam(defaultValue="ALL") String outcome,@RequestParam(defaultValue="0") int page) {
        return admin.logs(owner(a),search,outcome,page);
    }
    @PutMapping("/users/{id}/access") void access(Authentication a,@PathVariable long id,@Valid @RequestBody AccessChange change) {
        admin.access(owner(a),id,change.suspended(),change.reason());
    }
    @PostMapping("/users/{id}/revoke-sessions") void revoke(Authentication a,@PathVariable long id,@Valid @RequestBody Reason reason) {
        admin.revoke(owner(a),id,reason.reason());
    }
}
