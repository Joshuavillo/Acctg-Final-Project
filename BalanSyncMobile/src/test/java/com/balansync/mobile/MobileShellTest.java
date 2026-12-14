package com.balansync.mobile;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.*;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class MobileShellTest {
    private MobileShell shell;

    @BeforeAll static void startJavaFx() throws Exception {
        CountDownLatch ready = new CountDownLatch(1);
        Platform.startup(() -> { Platform.setImplicitExit(false); ready.countDown(); });
        assertTrue(ready.await(15, TimeUnit.SECONDS));
    }

    private void onFx(Callable<Void> action) throws Exception {
        FutureTask<Void> task = new FutureTask<>(() -> {
            if (shell != null) { shell.applyCss(); shell.layout(); }
            return action.call();
        }); Platform.runLater(task); task.get(30, TimeUnit.SECONDS);
    }

    private void click(String selector) {
        shell.applyCss(); shell.layout();
        Button target = (Button) shell.lookup(selector);
        assertNotNull(target, selector); target.fire();
        shell.applyCss(); shell.layout();
    }

    private void layout(int width, int height) {
        shell.resize(width, height);
        for (int i = 0; i < 4; i++) { shell.applyCss(); shell.layout(); }
        ScrollPane scroll = (ScrollPane)shell.lookup("#mobileScroll");
        assertTrue(scroll.getContent().getLayoutBounds().getWidth() <= scroll.getViewportBounds().getWidth() + 1,
                "Content must fit width " + width);
        for (Node node : shell.lookupAll(".label")) {
            Label label = (Label)node;
            if (label.isVisible() && label.isManaged())
                assertTrue(label.getHeight() >= label.prefHeight(label.getWidth()) - 1, "Label height: " + label.getText());
        }
    }

    @Test void signInSearchDetailsAndSignOutWorkAcrossScreenSizes() throws Exception {
        onFx(() -> {
            shell = new MobileShell(new DemoBookService()); new Scene(shell, 390, 844);
            for (int width : new int[] {320, 390, 768, 1200}) layout(width, 844);
            layout(390, 844); snapshot("login-phone.png");
            click("#mobileSignIn");
            assertFalse(((Label)shell.lookup("#mobileLoginError")).getText().isBlank());
            click("#mobileFillDemo");
            ((ToggleButton)shell.lookup("#mobilePasswordToggle")).fire();
            TextField visible = (TextField)shell.lookup("#mobilePasswordVisible");
            assertTrue(visible.isVisible()); assertEquals(DemoBookService.PASSWORD, visible.getText());
            visible.setText("wrong"); click("#mobileSignIn");
            return null;
        });
        // The API-style completion runs on the JavaFX queue before this next check.
        onFx(() -> {
            assertNull(shell.lookup("#mobileNavigation"));
            assertFalse(((Label)shell.lookup("#mobileLoginError")).getText().isBlank());
            click("#mobileFillDemo");
            click("#mobileSignIn");
            return null;
        });
        onFx(() -> {
            assertNotNull(shell.lookup("#mobileNavigation"));
            for (int width : new int[] {320, 390, 768, 1200}) {
                layout(width, 844);
                GridPane metrics = (GridPane)shell.lookup("#mobileMetrics");
                assertEquals(width < 768 ? 1 : 2, metrics.getColumnConstraints().size());
            }
            layout(1200, 844); snapshot("dashboard-desktop.png");
            layout(390, 844); snapshot("dashboard-phone.png");
            click("#mobileJournal"); layout(390, 844);
            assertEquals("3 entries", ((Label)shell.lookup("#mobileEntryCount")).getText());
            snapshot("journal-phone.png");
            ((TextField)shell.lookup("#mobileJournalSearch")).setText("RENT"); layout(390, 844);
            assertEquals("1 entry", ((Label)shell.lookup("#mobileEntryCount")).getText());
            click("#entry-JE-00003"); layout(390, 844);
            assertEquals("Office rent", ((Label)shell.lookup("#mobileEntryDescription")).getText());
            snapshot("entry-phone.png");
            click("#mobileEntryBack"); layout(390, 844);
            assertEquals("RENT", ((TextField)shell.lookup("#mobileJournalSearch")).getText());
            ((TextField)shell.lookup("#mobileJournalSearch")).setText("no match");
            assertEquals("0 entries", ((Label)shell.lookup("#mobileEntryCount")).getText());
            click("#mobileSignOut"); layout(390, 844);
            assertNull(shell.lookup("#mobileNavigation"));
            assertTrue(((PasswordField)shell.lookup("#mobilePassword")).getText().isEmpty());
            return null;
        });
    }

    @Test void failedServicesLeaveTheLoginUsable() throws Exception {
        onFx(() -> {
            shell = new MobileShell(new BookService() {
                public CompletionStage<BookSnapshot> signIn(String email, String password) {
                    return CompletableFuture.failedFuture(new IllegalStateException("Offline"));
                }
                public void signOut() { }
            });
            new Scene(shell, 390, 844); layout(390, 844);
            click("#mobileFillDemo"); click("#mobileSignIn");
            return null;
        });
        onFx(() -> {
            assertFalse(shell.lookup("#mobileSignIn").isDisabled());
            assertFalse(((Label)shell.lookup("#mobileLoginError")).getText().isBlank());
            assertNull(shell.lookup("#mobileNavigation"));
            return null;
        });
    }

    private void snapshot(String filename) throws Exception {
        var image = shell.snapshot(null, null);
        var buffered = new java.awt.image.BufferedImage((int)image.getWidth(), (int)image.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < buffered.getHeight(); y++) for (int x = 0; x < buffered.getWidth(); x++)
            buffered.setRGB(x, y, image.getPixelReader().getArgb(x, y));
        Path directory = Path.of("target", "previews"); Files.createDirectories(directory);
        javax.imageio.ImageIO.write(buffered, "png", directory.resolve(filename).toFile());
    }

    private static class OnlineService implements BookService {
        BookSnapshot book = new BookSnapshot("Online Tester", java.util.List.of(), java.util.List.of(
                new BookSnapshot.Account("100", "Cash", "Asset", "Debit", true),
                new BookSnapshot.Account("400", "Service Revenue", "Revenue", "Credit", true)));
        CompletableFuture<BookSnapshot.Entry> pendingSave;
        BookSnapshot.Entry submitted;
        boolean existing;
        int saves, refreshes, deletions, registrations;
        int resetRequests, resetFinishes;
        String resetEmail, resetPassword;
        CompletableFuture<String> pendingReset;
        ResetVerification verification = new ResetVerification("OK", 5, "reset-token");
        public boolean isDemo() { return false; }
        public CompletionStage<BookSnapshot> signIn(String email, String password) { return CompletableFuture.completedFuture(book); }
        public void signOut() { }
        public CompletionStage<String> requestPasswordReset(String email) {
            resetRequests++; resetEmail = email;
            return pendingReset == null ? CompletableFuture.completedFuture("challenge") : pendingReset;
        }
        public CompletionStage<ResetVerification> verifyPasswordReset(String challenge, String code) {
            assertEquals("challenge", challenge); return CompletableFuture.completedFuture(verification);
        }
        public CompletionStage<Void> finishPasswordReset(String challenge, String resetToken, String password) {
            assertEquals("challenge", challenge); assertEquals("reset-token", resetToken);
            resetFinishes++; resetPassword = password; return CompletableFuture.completedFuture(null);
        }
        public CompletionStage<Void> register(String name, String username, String email, String phone, String password) {
            registrations++; return CompletableFuture.completedFuture(null);
        }
        public CompletionStage<BookSnapshot> refresh() { refreshes++; return CompletableFuture.completedFuture(book); }
        public CompletionStage<BookSnapshot.Entry> save(BookSnapshot.Entry entry, boolean edit) {
            submitted = entry; existing = edit; saves++; pendingSave = new CompletableFuture<>(); return pendingSave;
        }
        public CompletionStage<Void> delete(BookSnapshot.Entry entry) { deletions++; return CompletableFuture.completedFuture(null); }
    }

    @Test void adminRefreshKeepsNavigationAndExistingRowsAndIgnoresLateResponses() throws Exception {
        var pending = new java.util.ArrayList<CompletableFuture<com.fasterxml.jackson.databind.JsonNode>>();
        OnlineService service = new OnlineService() {
            @Override public boolean isAdmin() { return true; }
            @Override public CompletionStage<com.fasterxml.jackson.databind.JsonNode> admin(String method, String path, com.fasterxml.jackson.databind.JsonNode body) {
                var future = new CompletableFuture<com.fasterxml.jackson.databind.JsonNode>(); pending.add(future); return future;
            }
        };
        onFx(() -> {
            shell = new MobileShell(service); new Scene(shell,390,844); layout(390,844);
            ((TextField)shell.lookup("#mobileEmail")).setText("Josh");
            ((PasswordField)shell.lookup("#mobilePassword")).setText("test-password"); click("#mobileSignIn"); return null;
        });
        onFx(() -> {
            click("#mobileAdmin"); assertFalse(shell.isDisabled());
            assertNull(shell.lookup("#mobileAdmin"));
            assertFalse(shell.lookup("#adminUsers").isDisabled()); assertFalse(shell.lookup("#mobileHome").isDisabled());
            assertNotNull(shell.lookup("#adminDataRows"));
            assertInstanceOf(HBox.class, shell.lookup(".admin-navigation"));
            assertEquals(4, ((HBox)shell.lookup(".admin-navigation")).getChildren().size());
            assertEquals("Activity", ((Button)shell.lookup("#adminActivitylogs")).getText());
            assertEquals("Activity logs", ((Button)shell.lookup("#adminActivitylogs")).getAccessibleText());
            assertFalse(((Button)shell.lookup("#adminActivitylogs")).isWrapText());
            assertEquals("Online", ((Label)shell.lookup("#mobileSyncStatus")).getText());
            assertEquals(javafx.scene.paint.Color.WHITE,
                    ((javafx.scene.layout.BackgroundFill)((Button)shell.lookup("#adminOverview")).getBackground().getFills().get(0)).getFill());
            assertEquals("Admin overview", ((Label)shell.lookup("#adminSectionTitle")).getText());
            assertEquals("Users, activity, and your cloud workspace.", ((Label)shell.lookup("#adminSectionSubtitle")).getText());
            assertSame(shell.lookup("#adminRefresh"), ((HBox)shell.lookup("#adminSectionHeading")).getChildren().get(1));
            assertNotNull(shell.lookup(".admin-intro-accent"));
            Button homeTab = (Button)shell.lookup("#mobileHome");
            assertNotNull(homeTab.getGraphic());
            javafx.scene.shape.SVGPath homeIcon = (javafx.scene.shape.SVGPath)homeTab.getGraphic().lookup(".nav-icon");
            assertEquals(javafx.scene.paint.Color.web("#E3F4EC"), homeIcon.getStroke());
            assertEquals(ScrollPane.ScrollBarPolicy.NEVER, ((ScrollPane)shell.lookup("#mobileScroll")).getVbarPolicy());
            layout(320, 844);
            for (Node tab : ((HBox)shell.lookup(".admin-navigation")).getChildren())
                assertTrue(tab.getBoundsInParent().getWidth() >= 40, "Admin tabs must fit the single-row navigation.");
            pending.get(0).complete(LocalBookStore.JSON.readTree("{\"users\":6,\"sessions\":5,\"newUsers7d\":1,\"suspended\":0,\"admins\":1,\"entries\":7,\"recentEvents\":[{\"action\":\"Sign in\",\"outcome\":\"Success\",\"actor\":\"admin\",\"target\":\"workspace\",\"occurredAt\":\"21:17\",\"detail\":\"Administrator signed in\"}]}")); return null;
        });
        final Node[] firstRow = new Node[1];
        onFx(() -> {
            for (int width : new int[]{320,390,768,1200}) layout(width,844);
            layout(390,844); snapshot("admin-overview-phone.png");
            assertEquals("Recent activity", ((Label)shell.lookup("#adminRecentActivity")).getText());
            firstRow[0] = ((VBox)shell.lookup("#adminDataRows")).getChildren().get(0);
            click("#adminRefresh");
            assertSame(firstRow[0],((VBox)shell.lookup("#adminDataRows")).getChildren().get(0));
            assertFalse(shell.lookup("#adminUsers").isDisabled());
            click("#adminUsers");
            assertEquals("Users", ((Label)shell.lookup("#adminSectionTitle")).getText());
            assertEquals("Manage user access and account status.", ((Label)shell.lookup("#adminSectionSubtitle")).getText());
            assertSame(shell.lookup("#adminRefresh"), ((HBox)shell.lookup("#adminSectionHeading")).getChildren().get(1));
            pending.get(1).complete(LocalBookStore.JSON.readTree("{\"users\":99,\"recentEvents\":[]}"));
            pending.get(2).complete(LocalBookStore.JSON.readTree("{\"items\":[{\"id\":5,\"username\":\"tester\",\"fullName\":\"Test User\",\"email\":\"test@example.com\",\"role\":\"USER\"}],\"total\":1,\"pageSize\":50}"));
            return null;
        });
        onFx(() -> {
            assertNotNull(shell.lookup("#adminSearch")); assertNotNull(shell.lookup("#adminAccess-5"));
            layout(320,844); snapshot("admin-users-phone.png");
            click("#adminRefresh"); assertTrue(shell.lookup("#adminAccess-5").isDisabled());
            pending.get(3).completeExceptionally(new ApiBookService.ApiFailure("Offline",false,0)); return null;
        });
        onFx(() -> {
            assertNotNull(shell.lookup("#adminAccess-5")); assertTrue(shell.lookup("#adminAccess-5").isDisabled());
            assertFalse(shell.lookup("#adminActivitylogs").isDisabled());
            click("#adminActivitylogs");
            assertEquals("Activity logs", ((Label)shell.lookup("#adminSectionTitle")).getText());
            assertSame(shell.lookup("#adminRefresh"), ((HBox)shell.lookup("#adminSectionHeading")).getChildren().get(1));
            click("#adminSystemstatus");
            assertEquals("System status", ((Label)shell.lookup("#adminSectionTitle")).getText());
            assertSame(shell.lookup("#adminRefresh"), ((HBox)shell.lookup("#adminSectionHeading")).getChildren().get(1));
            click("#mobileHome"); assertNull(shell.lookup("#mobileAdminConsole")); return null;
        });
    }

    @Test void accountAndSettingsTabsShowUsefulSessionAndSyncControls() throws Exception {
        OnlineService service = new OnlineService();
        signInOnline(service);
        onFx(() -> {
            for (int width : new int[]{320, 390, 768}) {
                layout(width, 844);
                assertNotNull(shell.lookup("#mobileAccount"));
                assertNotNull(shell.lookup("#mobileSettings"));
            }
            assertTrue(shell.lookup("#mobileHome").getStyleClass().contains("nav-selected"));
            assertEquals(javafx.scene.paint.Color.web("#123D2D"),
                    ((javafx.scene.layout.BackgroundFill)((HBox)shell.lookup("#mobileNavigation")).getBackground().getFills().get(0)).getFill());
            click("#mobileAccount");
            assertTrue(shell.lookup("#mobileAccount").getStyleClass().contains("nav-selected"));
            assertEquals(javafx.scene.paint.Color.WHITE,
                    ((javafx.scene.layout.BackgroundFill)((Button)shell.lookup("#mobileAccount")).getBackground().getFills().get(0)).getFill());
            assertEquals(javafx.scene.paint.Color.web("#123D2D"),
                    ((javafx.scene.shape.SVGPath)((Button)shell.lookup("#mobileAccount")).getGraphic().lookup(".nav-icon")).getStroke());
            layout(390, 844); snapshot("account-phone.png");
            VBox accountContent = (VBox)((VBox)((ScrollPane)shell.lookup("#mobileScroll")).getContent())
                    .getChildren().get(0);
            assertEquals("Account", ((Label)accountContent.getChildren().get(0)).getText());
            VBox identity = (VBox)accountContent.getChildren().get(1);
            assertEquals("Online Tester", ((Label)identity.getChildren().get(1)).getText());
            assertNotNull(shell.lookup("#mobileAccountSignOut"));
            click("#mobileSettings");
            assertTrue(shell.lookup("#mobileSettings").getStyleClass().contains("nav-selected"));
            assertNotNull(shell.lookup("#mobileSettingsSyncStatus"));
            assertNotNull(shell.lookup("#mobileSettingsRefresh"));
            assertNull(shell.lookup("#mobileSettingsReviewSync"));
            snapshot("settings-phone.png");
            ((Button)shell.lookup("#mobileSettingsRefresh")).fire();
            return null;
        });
        onFx(() -> {
            assertEquals(1, service.refreshes);
            assertNotNull(shell.lookup("#mobileSettings"));
            VBox settingsContent = (VBox)((VBox)((ScrollPane)shell.lookup("#mobileScroll")).getContent())
                    .getChildren().get(0);
            assertEquals("Settings", ((Label)settingsContent.getChildren().get(0)).getText());
            return null;
        });
    }

    @Test void registrationSharesResponsiveBrandPanelWithLogin() throws Exception {
        onFx(() -> {
            shell = new MobileShell(new OnlineService()); new Scene(shell,390,844); layout(390,844);
            assertNotNull(shell.lookup("#mobileBrandPanel")); click("#mobileRegister");
            for (int width : new int[]{320,390,768,1200}) layout(width,844);
            layout(1200,844); snapshot("registration-tablet.png");
            Node panel = shell.lookup("#mobileBrandPanel");
            Node input = shell.lookup("#mobileFullName");
            assertTrue(panel.localToScene(panel.getBoundsInLocal()).getMaxX() < input.localToScene(input.getBoundsInLocal()).getMinX());
            layout(390,844); snapshot("registration-phone.png");
            assertTrue(panel.localToScene(panel.getBoundsInLocal()).getMaxY() < input.localToScene(input.getBoundsInLocal()).getMinY());
            return null;
        });
    }

    @Test void recoversPasswordWithCodeValidationAndReturnsToSignIn() throws Exception {
        OnlineService service = new OnlineService();
        onFx(() -> {
            shell = new MobileShell(service); new Scene(shell, 390, 844);
            click("#mobileForgotPassword"); click("#mobileSendResetCode");
            assertEquals(0, service.resetRequests);
            ((TextField)shell.lookup("#mobileResetEmail")).setText("tester@example.com");
            click("#mobileSendResetCode"); assertTrue(shell.isDisabled()); return null;
        });
        onFx(() -> {
            assertEquals("tester@example.com", service.resetEmail);
            for (int width : new int[] {320, 390, 768}) layout(width, 844);
            layout(390, 844); snapshot("recovery-code-phone.png");
            assertNull(shell.lookup("#mobileFinishReset"));
            service.verification = new BookService.ResetVerification("WRONG", 4, "");
            ((TextField)shell.lookup("#mobileResetCode")).setText("000000");
            click("#mobileVerifyResetCode"); return null;
        });
        onFx(() -> {
            assertTrue(((Label)shell.lookup("#mobileResetStatus")).getText().contains("4 attempts"));
            assertNull(shell.lookup("#mobileFinishReset"));
            service.verification = new BookService.ResetVerification("OK", 4, "reset-token");
            ((TextField)shell.lookup("#mobileResetCode")).setText("123456");
            click("#mobileVerifyResetCode"); return null;
        });
        onFx(() -> {
            ((PasswordField)shell.lookup("#mobileResetPassword")).setText("new-password-123");
            ((PasswordField)shell.lookup("#mobileResetConfirm")).setText("different");
            click("#mobileFinishReset"); assertEquals(0, service.resetFinishes);
            ((PasswordField)shell.lookup("#mobileResetConfirm")).setText("new-password-123");
            click("#mobileFinishReset");
            assertEquals("", ((PasswordField)shell.lookup("#mobileResetPassword")).getText()); return null;
        });
        onFx(() -> {
            assertEquals(1, service.resetFinishes); assertEquals("new-password-123", service.resetPassword);
            assertNotNull(shell.lookup("#mobileSignIn"));
            assertTrue(((Label)shell.lookup("#mobileLoginError")).getText().contains("Password updated"));
            assertEquals("", ((PasswordField)shell.lookup("#mobilePassword")).getText()); return null;
        });
    }

    @Test void expiredOrLockedRecoveryRequiresNewCodeAndBackDiscardsLateResponse() throws Exception {
        OnlineService service = new OnlineService();
        for (String status : new String[] {"EXPIRED", "LOCKED", "NO_CODE"}) {
            onFx(() -> {
                shell = new MobileShell(service); new Scene(shell, 390, 844);
                click("#mobileForgotPassword");
                ((TextField)shell.lookup("#mobileResetEmail")).setText("tester@example.com");
                click("#mobileSendResetCode"); return null;
            });
            onFx(() -> {
                service.verification = new BookService.ResetVerification(status, 0, "");
                ((TextField)shell.lookup("#mobileResetCode")).setText("123456");
                click("#mobileVerifyResetCode"); return null;
            });
            onFx(() -> {
                assertTrue(shell.lookup("#mobileVerifyResetCode").isDisabled());
                assertNull(shell.lookup("#mobileFinishReset"));
                click("#mobileResetRestart"); assertNotNull(shell.lookup("#mobileSendResetCode")); return null;
            });
        }
        onFx(() -> {
            service.pendingReset = new CompletableFuture<>();
            click("#mobileSendResetCode");
            shell.getOnKeyPressed().handle(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED,
                    "", "", javafx.scene.input.KeyCode.ESCAPE, false, false, false, false));
            service.pendingReset.complete("late-challenge"); return null;
        });
        onFx(() -> {
            assertNotNull(shell.lookup("#mobileSignIn")); assertNull(shell.lookup("#mobileResetCode"));
            assertFalse(shell.isDisabled()); return null;
        });
    }

    private void signInOnline(OnlineService service) throws Exception {
        onFx(() -> {
            shell = new MobileShell(service); new Scene(shell, 390, 844); layout(390, 844);
            assertNull(shell.lookup("#mobileFillDemo"));
            ((TextField)shell.lookup("#mobileEmail")).setText("tester");
            ((PasswordField)shell.lookup("#mobilePassword")).setText("password123");
            click("#mobileSignIn"); return null;
        });
        onFx(() -> { assertNotNull(shell.lookup("#mobileNavigation")); return null; });
    }

    @SuppressWarnings("unchecked")
    private void fillEntry() {
        ((TextField)shell.lookup("#mobileEntryText")).setText("Client payment");
        ((TextField)shell.lookup("#mobileEntryAmount")).setText("125.75");
        ((ComboBox<BookSnapshot.Account>)shell.lookup("#mobileDebitAccount")).getSelectionModel().select(0);
        ((ComboBox<BookSnapshot.Account>)shell.lookup("#mobileCreditAccount")).getSelectionModel().select(1);
    }

    @Test void onlineScreensSaveEditDeleteAndFitPhoneWidths() throws Exception {
        OnlineService service = new OnlineService(); signInOnline(service);
        onFx(() -> {
            for (String id : java.util.List.of("mobileAccounts", "mobileReports", "mobileJournal")) {
                ((Button)shell.lookup("#" + id)).fire();
                for (int width : new int[]{320,390,768}) layout(width,844);
            }
            click("#mobileNewEntry");
            for (int width : new int[]{320,390,768}) layout(width,844);
            layout(390,844); fillEntry(); snapshot("online-new-entry.png");
            ((TextField)shell.lookup("#mobileEntryAmount")).setText("12.345");
            click("#mobileSaveEntry"); assertEquals(0, service.saves);
            ((TextField)shell.lookup("#mobileEntryAmount")).setText("125.75");
            click("#mobileSaveEntry");
            assertEquals(1, service.saves); assertTrue(shell.isDisabled());
            assertFalse(service.existing); assertEquals(new java.math.BigDecimal("125.75"), service.submitted.amount());
            service.pendingSave.complete(new BookSnapshot.Entry("JE-00045", service.submitted.date(), service.submitted.description(),
                    service.submitted.debitAccount(), service.submitted.creditAccount(), service.submitted.amount())); return null;
        });
        onFx(() -> {
            assertFalse(shell.isDisabled()); assertNotNull(shell.lookup("#mobileEntryDetails"));
            click("#mobileEditEntry"); layout(390,844);
            ((TextField)shell.lookup("#mobileEntryText")).setText("Corrected description");
            click("#mobileSaveEntry"); assertTrue(service.existing);
            service.pendingSave.complete(service.submitted); return null;
        });
        onFx(() -> {
            assertEquals("Corrected description", ((Label)shell.lookup("#mobileEntryDescription")).getText());
            click("#mobileReports"); layout(390,844); snapshot("online-reports.png");
            click("#mobileAccounts"); click("#account-100");
            layout(320,844); assertNotNull(shell.lookup("#entry-JE-00045"));
            click("#entry-JE-00045");
            click("#mobileDeleteEntry"); assertEquals(0, service.deletions);
            click("#mobileConfirmDelete"); return null;
        });
        onFx(() -> {
            assertEquals(1, service.deletions); assertEquals("0 entries", ((Label)shell.lookup("#mobileEntryCount")).getText()); return null;
        });
    }

    @Test void uncertainSaveRequiresRefreshBeforeAnotherWrite() throws Exception {
        OnlineService service = new OnlineService(); signInOnline(service);
        onFx(() -> {
            click("#mobileJournal"); click("#mobileNewEntry"); fillEntry();
            click("#mobileSaveEntry");
            service.pendingSave.completeExceptionally(new java.io.IOException("Lost response")); return null;
        });
        onFx(() -> {
            assertEquals(1, service.saves); assertNull(shell.lookup("#mobileSaveEntry"));
            assertNull(shell.lookup("#mobileNavigation")); assertFalse(shell.isDisabled());
            layout(320,844); click("#mobileRecoverWrite"); return null;
        });
        onFx(() -> { assertEquals(1, service.refreshes); assertNotNull(shell.lookup("#mobileNavigation")); return null; });
    }

    @Test void registrationValidatesPasswordAndConfirmsCreation() throws Exception {
        OnlineService service = new OnlineService();
        onFx(() -> {
            shell = new MobileShell(service); new Scene(shell,390,844);
            click("#mobileRegister"); layout(320,844);
            ((TextField)shell.lookup("#mobileFullName")).setText("Tester");
            ((TextField)shell.lookup("#mobileUsername")).setText("tester");
            ((TextField)shell.lookup("#mobileRegistrationEmail")).setText("tester@example.com");
            ((PasswordField)shell.lookup("#mobileRegistrationPassword")).setText("secure123");
            click("#mobileCreateAccount"); assertEquals(0, service.registrations);
            ((PasswordField)shell.lookup("#mobilePasswordConfirm")).setText("secure123");
            click("#mobileCreateAccount"); return null;
        });
        onFx(() -> {
            assertEquals(1, service.registrations); assertTrue(shell.lookup("#mobileCreateAccount").isDisabled());
            assertTrue(((Label)shell.lookup("#mobileRegisterStatus")).getText().contains("Account created")); return null;
        });
    }
}

