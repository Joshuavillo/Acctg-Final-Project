package com.balansync.mobile;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;

class DemoBookServiceTest {
    @Test void demoTotalsReconcileAndEntriesAreReadOnly() {
        BookSnapshot book = new DemoBookService().signIn(DemoBookService.EMAIL, DemoBookService.PASSWORD)
                .toCompletableFuture().join();
        assertEquals(3, book.entries().size());
        assertEquals(new BigDecimal("11300.00"), book.cashBalance());
        assertEquals(new BigDecimal("13700.00"), book.totalDebits());
        assertEquals(book.totalDebits(), book.totalCredits());
        assertThrows(UnsupportedOperationException.class, () -> book.entries().clear());
    }

    @Test void realOrIncorrectCredentialsAreNotAcceptedAsDemoLogin() {
        BookService service = new DemoBookService();
        assertThrows(CompletionException.class, () -> service.signIn("someone@example.com", "password").toCompletableFuture().join());
        assertThrows(CompletionException.class, () -> service.signIn(DemoBookService.EMAIL, "wrong").toCompletableFuture().join());
        assertEquals("Demo User", service.signIn(" DEMO@BALANSYNC.LOCAL ", DemoBookService.PASSWORD)
                .toCompletableFuture().join().displayName());
    }
}

