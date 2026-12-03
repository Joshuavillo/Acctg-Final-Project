package com.balansync.mobile;

import java.util.concurrent.CompletionStage;
import java.util.concurrent.CompletableFuture;

/** Mobile operations are asynchronous; database credentials never enter the client. */
public interface BookService {
    CompletionStage<BookSnapshot> signIn(String email, String password);
    void signOut();
    default boolean isDemo() { return true; }
    default CompletionStage<Void> register(String name, String username, String email, String phone, String password) { return unsupported(); }
    default CompletionStage<String> requestPasswordReset(String email) { return unsupported(); }
    default CompletionStage<ResetVerification> verifyPasswordReset(String challenge, String code) { return unsupported(); }
    default CompletionStage<Void> finishPasswordReset(String challenge, String resetToken, String newPassword) { return unsupported(); }
    record ResetVerification(String status, int attemptsLeft, String resetToken) { }
    default CompletionStage<BookSnapshot> refresh() { return unsupported(); }
    default CompletionStage<BookSnapshot.Entry> save(BookSnapshot.Entry entry, boolean existing) { return unsupported(); }
    default CompletionStage<Void> delete(BookSnapshot.Entry entry) { return unsupported(); }
    private static <T> CompletionStage<T> unsupported() {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Available when connected to your online account."));
    }
}

