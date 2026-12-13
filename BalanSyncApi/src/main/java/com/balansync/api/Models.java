package com.balansync.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public final class Models {
    private Models() { }
    public record Login(@NotBlank @Size(max=191) String identifier,
                        @NotBlank @Size(max=256) String password) { }
    public record Registration(@NotBlank @Size(max=255) String fullName,
        @NotBlank @Size(max=191) String username, @NotBlank @Email @Size(max=191) String email,
        @NotNull @Size(max=32) String phone, @NotBlank @Size(min=8,max=256) String password) { }
    public record Account(@NotBlank @Pattern(regexp="[A-Za-z0-9-]{1,30}") String number,
        @NotBlank @Size(max=191) String name,
        @NotNull @Pattern(regexp="Asset|Liability|Equity|Revenue|Expense") String type,
        @NotNull @Size(max=100) String category,
        @NotNull @Pattern(regexp="Debit|Credit") String normalBalance, boolean active) { }
    public record Entry(@NotNull LocalDate date, @NotBlank @Size(max=32) String entryNumber,
        @NotBlank @Size(max=500) String description, @NotBlank @Size(max=191) String debitAccount,
        @NotBlank @Size(max=191) String creditAccount,
        @NotNull @DecimalMin(value="0",inclusive=false) @Digits(integer=16,fraction=2) BigDecimal amount) {
        public boolean adjustment() { return entryNumber.startsWith("AJ-"); }
    }
    public record Batch(@NotEmpty @Size(max=500) List<@NotNull @Valid Entry> entries) { }
    public record Session(long userId, String fullName, String email, String username, LocalDate memberSince,
                          Map<String,String> preferences, List<Account> accounts, List<Entry> entries) { }
    public record LoginResult(String token, Session session, String syncRevision, boolean admin) {
        public LoginResult(String token, Session session) { this(token, session, SyncService.revision(session), false); }
        public LoginResult(String token, Session session, boolean admin) { this(token, session, SyncService.revision(session), admin); }
    }
    public record Profile(@NotBlank @Size(max=255) String fullName, @NotBlank @Size(max=191) String username,
        @NotBlank @Email @Size(max=191) String email, @NotNull Map<String,String> preferences) { }
    public record PasswordChange(@NotBlank @Size(max=256) String currentPassword,
                                 @NotBlank @Size(min=8,max=256) String newPassword) { }
    public record Password(@NotBlank @Size(max=256) String password) { }
    public record ResetRequest(@NotBlank @Email(regexp="^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") @Size(max=191) String email) {
        public ResetRequest { if (email != null) email = email.trim(); }
    }
    public record ResetVerify(@NotBlank @Size(max=100) String challenge,
                              @NotNull @Pattern(regexp="[0-9]{6}") String code) { }
    public record ResetFinish(@NotBlank @Size(max=100) String challenge,
        @NotBlank @Size(max=100) String resetToken, @NotBlank @Size(min=8,max=256) String newPassword) { }
    public record ResetResult(String status, int attemptsLeft, String resetToken) { }
}
