package com.balansync.api;

import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
class SyncController {
    private final SyncService sync;
    SyncController(SyncService sync) { this.sync=sync; }
    @GetMapping("/sync") SyncService.Snapshot snapshot(Authentication auth) {
        return sync.snapshot((Long)auth.getPrincipal());
    }
    @PostMapping("/sync") SyncService.Receipt apply(Authentication auth, @Valid @RequestBody SyncService.Operation operation) {
        return sync.apply((Long)auth.getPrincipal(),operation);
    }
}
