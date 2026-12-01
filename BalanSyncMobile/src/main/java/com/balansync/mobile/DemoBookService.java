package com.balansync.mobile;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Public sample credentials only. This is not production authentication. No network or database writes. */
public final class DemoBookService implements BookService {
    public static final String EMAIL = "demo@balansync.local";
    public static final String PASSWORD = "Demo1234!";

    @Override public CompletionStage<BookSnapshot> signIn(String email, String password) {
        if (!EMAIL.equalsIgnoreCase(email.trim()) || !PASSWORD.equals(password))
            return CompletableFuture.failedFuture(new IllegalArgumentException("Use the demo login shown below."));
        return CompletableFuture.completedFuture(new BookSnapshot("Demo User", List.of(
                new BookSnapshot.Entry("JE-00003", LocalDate.of(2026, 11, 16), "Office rent",
                        "Rent Expense", "Cash", new BigDecimal("1200.00")),
                new BookSnapshot.Entry("JE-00002", LocalDate.of(2026, 11, 15), "Design services received",
                        "Cash", "Service Revenue", new BigDecimal("2500.00")),
                new BookSnapshot.Entry("JE-00001", LocalDate.of(2026, 11, 14), "Opening investment",
                        "Cash", "Owner's Capital", new BigDecimal("10000.00"))
        )));
    }

    @Override public void signOut() { /* No session is stored by the demo service. */ }
}

