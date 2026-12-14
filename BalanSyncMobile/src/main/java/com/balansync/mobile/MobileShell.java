package com.balansync.mobile;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.format.DateTimeFormatter;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.List;
import java.util.Locale;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;

/** Touch-sized online accounting screens, with an explicit read-only demo mode. */
public final class MobileShell extends BorderPane {
    private final BookService service;
    private final DecimalFormat currency = new DecimalFormat("\u20b1#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
    private final DateTimeFormatter dateFormat = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH);
    private BookSnapshot book;
    private String journalSearch = "";
    private int requestVersion;
    private Runnable backAction;
    private MobileAdminPane adminPane;
    private Runnable currentPage;
    private boolean syncing;
    private int sessionVersion;
    private boolean dataPage;

    public MobileShell(BookService service) {
        this.service = service;
        getStyleClass().add("mobile-root");
        getStylesheets().add(getClass().getResource("mobile.css").toExternalForm());
        setOnKeyPressed(event -> {
            if (event.getCode() == javafx.scene.input.KeyCode.ESCAPE && backAction != null) {
                backAction.run(); event.consume();
            }
        });
        showLogin();
    }

    private void showLogin() {
        showLogin("", "");
    }

    private void showLogin(String identifier, String message) {
        ++sessionVersion; dataPage = false;
        setTop(null); setBottom(null); backAction = null;
        TextField email = new TextField(); email.setId("mobileEmail"); email.setPromptText("Email address");
        email.setText(identifier);
        email.setAccessibleText("Email address or username");
        email.setPromptText("Email address or username");
        PasswordField password = new PasswordField(); password.setId("mobilePassword"); password.setPromptText("Password");
        TextField visible = new TextField(); visible.setId("mobilePasswordVisible");
        visible.textProperty().bindBidirectional(password.textProperty());
        ToggleButton reveal = new ToggleButton("Show"); reveal.setId("mobilePasswordToggle");
        reveal.setAccessibleText("Show password"); reveal.setMinWidth(64);
        password.visibleProperty().bind(reveal.selectedProperty().not());
        password.managedProperty().bind(password.visibleProperty());
        visible.visibleProperty().bind(reveal.selectedProperty()); visible.managedProperty().bind(visible.visibleProperty());
        reveal.selectedProperty().addListener((o, before, after) -> {
            reveal.setText(after ? "Hide" : "Show"); reveal.setAccessibleText(after ? "Hide password" : "Show password");
        });
        HBox passwordRow = new HBox(8, password, visible, reveal);
        for (TextField field : List.of(email, password, visible)) { field.setMinWidth(0); HBox.setHgrow(field, Priority.ALWAYS); }
        Label error = label(message, "error"); error.setId("mobileLoginError");
        error.managedProperty().bind(error.textProperty().isNotEmpty());
        Button signIn = button(service.isDemo() ? "Sign in to demo" : "Sign in", "mobileSignIn", "primary");
        signIn.setDefaultButton(true);
        signIn.setOnAction(event -> {
            if (email.getText().isBlank() || password.getText().isBlank()) {
                error.setText("Enter your email or username and password."); return;
            }
            error.setText(""); signIn.setDisable(true); signIn.setText("Signing in…");
            int request = ++requestVersion;
            service.signIn(email.getText(), password.getText()).whenComplete((snapshot, failure) -> Platform.runLater(() -> {
                if (request != requestVersion) return;
                signIn.setDisable(false); signIn.setText(service.isDemo() ? "Sign in to demo" : "Sign in");
                if (failure != null || snapshot == null) {
                    error.setText(failure == null ? "The server returned no books." : failureMessage(failure)); return;
                }
                password.clear(); book = snapshot; journalSearch = ""; showHome();
            }));
        });
        Button fill = button("Fill demo login", "mobileFillDemo", "secondary");
        fill.setOnAction(event -> { email.setText(DemoBookService.EMAIL); password.setText(DemoBookService.PASSWORD); error.setText(""); });
        VBox form = card(label("Welcome back", "section-title"),
                field("Email or username", email), field("Password", passwordRow), error, signIn);
        if (service.isDemo()) form.getChildren().addAll(label("Preview only · Sample data", "demo-badge"), fill,
                label("Demo email: " + DemoBookService.EMAIL + "\nDemo password: " + DemoBookService.PASSWORD, "small"));
        else {
            Button register = button("Create account", "mobileRegister", "secondary");
            register.setOnAction(event -> { ++requestVersion; service.signOut(); showRegister(); });
            Button forgot = button("Forgot password?", "mobileForgotPassword", "text-button");
            forgot.setOnAction(event -> {
                ++requestVersion; service.signOut(); password.clear(); showResetRequest(email.getText());
            });
            form.getChildren().addAll(forgot, register, label(service.usesLocalStorage()
                    ? "Use your Windows account. Sign in online once to save encrypted books on this device. Changes upload when you press Sync."
                    : "Use the same account as your Windows app. Internet access is required.", "muted"));
        }
        form.setMaxWidth(430);
        VBox content = new VBox(new MobileAuthLayout(form)); content.setAlignment(Pos.TOP_CENTER);
        showContent(content);
    }

    private void showHome() {
        if (book == null) return;
        dataPage = true;
        currentPage = this::showHome;
        showHeader("Overview"); showNavigation("mobileHome");
        VBox greeting = new VBox(6, label("Good day, " + book.displayName() + "!", "page-title"),
                label(service.isDemo() ? "A quick look at your sample books." : "A quick look at your saved books.", "muted"));
        greeting.getStyleClass().add("greeting");
        GridPane metrics = new GridPane(); metrics.setId("mobileMetrics"); metrics.setHgap(12); metrics.setVgap(12);
        List<VBox> cards = List.of(metric("Cash balance", money(book.cashBalance())),
                metric("Journal entries", String.valueOf(book.entries().size())),
                metric("Total debits", money(book.totalDebits())), metric("Total credits", money(book.totalCredits())));
        metrics.widthProperty().addListener((o, before, after) -> arrangeMetrics(metrics, cards, after.doubleValue()));
        arrangeMetrics(metrics, cards, getWidth());
        Button view = button("View all", "mobileViewEntries", "text-button");
        view.setOnAction(event -> showJournal());
        HBox recentHeader = row(label("Recent entries", "section-title"), view);
        VBox recent = card(recentHeader);
        book.entries().stream().limit(3).forEach(entry -> recent.getChildren().add(entryRow(entry, false)));
        if (book.entries().isEmpty()) recent.getChildren().add(label("No journal entries yet.", "muted"));
        showContent(new VBox(16, greeting, metrics, recent));
    }

    private void showJournal() {
        if (book == null) return;
        dataPage = true;
        currentPage = this::showJournal;
        showHeader("Journal entries"); showNavigation("mobileJournal");
        TextField search = new TextField(journalSearch); search.setId("mobileJournalSearch");
        search.setPromptText("Search entries or accounts");
        search.setAccessibleText("Search journal entries"); search.setMinWidth(0);
        VBox entries = new VBox(10); entries.setId("mobileJournalEntries");
        Label count = label("", "muted"); count.setId("mobileEntryCount");
        Runnable filter = () -> {
            journalSearch = search.getText(); String query = journalSearch.strip().toLowerCase(Locale.ROOT);
            List<BookSnapshot.Entry> matches = book.entries().stream().filter(entry ->
                    (entry.number() + " " + entry.description() + " " + entry.debitAccount() + " " + entry.creditAccount())
                            .toLowerCase(Locale.ROOT).contains(query)).toList();
            entries.getChildren().clear();
            matches.forEach(entry -> entries.getChildren().add(entryRow(entry, true)));
            count.setText(matches.size() + (matches.size() == 1 ? " entry" : " entries"));
            if (matches.isEmpty()) entries.getChildren().add(card(label("No matching entries", "section-title"),
                    label("Try a description, entry number, or account name.", "muted")));
        };
        search.textProperty().addListener((o, before, after) -> filter.run()); filter.run();
        VBox content = new VBox(14, label("Your journal", "page-title"), search, count, entries);
        if (!service.isDemo()) {
            Button add = button("New journal entry", "mobileNewEntry", "primary");
            add.setOnAction(event -> showEntryForm(null)); content.getChildren().add(1, add);
        }
        showContent(content); backAction = this::showHome;
    }

    private void showEntry(BookSnapshot.Entry entry, boolean fromJournal) {
        dataPage = true;
        currentPage = () -> book.entries().stream().filter(e -> e.number().equals(entry.number())).findFirst()
                .ifPresentOrElse(e -> showEntry(e, fromJournal), this::showJournal);
        showHeader("Entry details"); showNavigation(fromJournal ? "mobileJournal" : "mobileHome");
        Button back = button("‹ Back", "mobileEntryBack", "secondary"); back.setMaxWidth(120);
        back.setOnAction(event -> { if (fromJournal) showJournal(); else showHome(); });
        Label title = label(entry.description(), "page-title"); title.setId("mobileEntryDescription");
        VBox details = card(label(entry.number(), "demo-badge"), title,
                label(entry.date().format(dateFormat), "muted"), new Separator(),
                label("Amount", "muted"), label(money(entry.amount()), "metric-value"),
                new Separator(), label("Debit account", "muted"), label(entry.debitAccount(), "section-title"),
                label("Credit account", "muted"), label(entry.creditAccount(), "section-title"));
        details.setId("mobileEntryDetails");
        if (!service.isDemo()) {
            Button edit = button("Edit entry", "mobileEditEntry", "secondary");
            edit.setOnAction(event -> showEntryForm(entry));
            Button delete = button("Delete entry", "mobileDeleteEntry", "secondary");
            delete.setOnAction(event -> showDelete(entry));
            details.getChildren().addAll(edit, delete);
        }
        showContent(new VBox(16, back, details)); backAction = () -> { if (fromJournal) showJournal(); else showHome(); };
    }

    private void showHeader(String title) {
        Label name = label("BalanSync", "header-brand");
        Button logout = button("Sign out", "mobileSignOut", "text-button");
        logout.setOnAction(event -> signOut());
        VBox header = new VBox(2, row(name, logout));
        if (service.isDemo()) header.getChildren().add(label(title + " · Sample data · Read-only", "small"));
        else {
            Button refresh = button(service.usesLocalStorage() ? "Sync" : "Refresh", "mobileRefresh", "primary");
            refresh.setDisable(syncing);
            String statusText = title.equals("Admin console") && !service.usesLocalStorage()
                    ? "Online" : service.usesLocalStorage() ? service.syncStatus() : title;
            Label status = label(statusText, "sync-status"); status.setId("mobileSyncStatus");
            refresh.setOnAction(event -> refresh(status, refresh));
            header.getChildren().add(row(status, refresh));
            if (service.hasSyncConflict()) {
                Button review = button("Review sync conflict", "mobileReviewSync", "secondary");
                review.setOnAction(e -> showSyncReview()); header.getChildren().add(review);
            }
            if (service.isAdmin() && !title.equals("Admin console")) {
                Button admin = button("Admin console", "mobileAdmin", "text-button"); admin.setOnAction(e -> showAdmin());
                header.getChildren().add(admin);
            }
        }
        header.getStyleClass().add("app-header"); setTop(header);
    }

    private void signOut() {
        ++requestVersion; service.signOut(); book = null; journalSearch = ""; showLogin();
    }

    private void showNavigation(String selectedId) {
        Button home = navigationButton("Home", "mobileHome",
                "M3 10 L12 3 L21 10 M5 9 V21 H10 V15 H14 V21 H19 V9");
        Button journal = navigationButton("Journal", "mobileJournal",
                "M5 3 H19 V21 H5 Z M8 7 H16 M8 11 H16 M8 15 H15");
        home.setOnAction(event -> showHome()); journal.setOnAction(event -> showJournal());
        HBox nav = new HBox(8, home, journal); nav.setId("mobileNavigation"); nav.getStyleClass().add("navigation");
        if (!service.isDemo()) {
            Button accounts = navigationButton("Books", "mobileAccounts",
                    "M4 5 Q4 4 5 4 H10 Q12 4 12 6 V20 Q10 18 5 18 Q4 18 4 19 Z M20 5 Q20 4 19 4 H14 Q12 4 12 6 V20 Q14 18 19 18 Q20 18 20 19 Z");
            Button reports = navigationButton("Reports", "mobileReports",
                    "M4 20 H20 M7 17 V12 M12 17 V5 M17 17 V9");
            accounts.setOnAction(e -> showAccounts()); reports.setOnAction(e -> showReports());
            nav.getChildren().addAll(accounts, reports);
        }
        Button account = navigationButton("Account", "mobileAccount",
                "M12 12 A4 4 0 1 0 12 4 A4 4 0 0 0 12 12 M4 21 C4 17 7 15 12 15 C17 15 20 17 20 21");
        Button settings = navigationButton("Settings", "mobileSettings",
                "M12 8 A4 4 0 1 0 12 16 A4 4 0 1 0 12 8 M12 2 V4 M12 20 V22 M4.93 4.93 L6.34 6.34 M17.66 17.66 L19.07 19.07 M2 12 H4 M20 12 H22 M4.93 19.07 L6.34 17.66 M17.66 6.34 L19.07 4.93");
        account.setOnAction(e -> showAccount()); settings.setOnAction(e -> showSettings());
        nav.getChildren().addAll(account, settings);
        for (Node node : nav.getChildren()) { Button tab = (Button) node; tab.setMinWidth(0); tab.setPrefWidth(1); HBox.setHgrow(tab, Priority.ALWAYS); }
        if (selectedId != null) {
            for (Node node : nav.getChildren()) {
                Button tab = (Button)node;
                tab.getStyleClass().remove("nav-button");
                tab.getStyleClass().add(selectedId.equals(tab.getId()) ? "nav-selected" : "nav-button");
            }
        }
        setBottom(nav);
    }

    private void showAccount() {
        if (book == null) return;
        dataPage = false;
        currentPage = this::showAccount;
        showHeader("Account"); showNavigation("mobileAccount");
        VBox identity = card(label("SIGNED-IN ACCOUNT", "small"),
                label(book.displayName(), "section-title"),
                label(service.isAdmin() ? "Administrator access" : "Standard account", "demo-badge"));
        VBox profile = card(label("Profile", "section-title"),
                label(service.isDemo()
                        ? "This sample profile is read-only."
                        : "To change your profile details or password, use the Windows app.", "muted"));
        VBox security = card(label("Books on this device", "section-title"),
                label(service.usesLocalStorage()
                        ? "Your local books are encrypted and unlock with your account password."
                        : service.isDemo() ? "Sample books are temporary and are not saved."
                                : "Books are loaded from your online account.", "muted"));
        Button logout = button("Sign out", "mobileAccountSignOut", "secondary");
        logout.setOnAction(e -> signOut());
        showContent(new VBox(14, label("Account", "page-title"), identity, profile, security, logout));
    }

    private void showSettings() {
        if (book == null) return;
        dataPage = false;
        currentPage = this::showSettings;
        showHeader("Settings"); showNavigation("mobileSettings");
        VBox appearance = card(label("Appearance", "section-title"),
                label("BalanSync green", "demo-badge"),
                label("The app uses its green leaf theme throughout.", "muted"));
        VBox sync = new VBox(10, label("Books and sync", "section-title"),
                label(service.usesLocalStorage()
                        ? "Changes stay encrypted on this device until you sync. Uploads never run automatically."
                        : service.isDemo() ? "Demo books are read-only and are not synced."
                                : "Refresh to load the latest books from your account.", "muted"));
        sync.getStyleClass().add("card");
        if (!service.isDemo()) {
            Label status = label(service.usesLocalStorage() ? service.syncStatus() : "Online", "sync-status");
            status.setId("mobileSettingsSyncStatus");
            Button refresh = button(service.usesLocalStorage() ? "Sync now" : "Refresh books",
                    "mobileSettingsRefresh", "primary");
            refresh.setOnAction(e -> refresh(status, refresh));
            sync.getChildren().addAll(status, refresh);
            if (service.hasSyncConflict()) {
                Button review = button("Review sync conflict", "mobileSettingsReviewSync", "secondary");
                review.setOnAction(e -> showSyncReview());
                sync.getChildren().add(review);
            }
        }
        VBox privacy = card(label("Privacy and security", "section-title"),
                label("Sign out to close this session. Encrypted local books remain on this device until its app data is cleared.", "muted"));
        showContent(new VBox(14, label("Settings", "page-title"), appearance, sync, privacy));
    }

    private void showContent(VBox content) {
        if (adminPane != null) { adminPane.dispose(); adminPane = null; }
        backAction = null; ++requestVersion;
        content.setMinWidth(0); content.setMaxWidth(900); content.setMinHeight(Region.USE_PREF_SIZE);
        VBox wrapper = new VBox(content); wrapper.setMinWidth(0); wrapper.setAlignment(Pos.TOP_CENTER);
        wrapper.getStyleClass().add("screen-content");
        ScrollPane scroll = new ScrollPane(wrapper); scroll.setId("mobileScroll"); scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER); scroll.setMinWidth(0);
        setCenter(scroll);
    }

    private static Button navigationButton(String title, String id, String path) {
        Button button = button(title, id, "nav-button");
        javafx.scene.shape.SVGPath icon = new javafx.scene.shape.SVGPath();
        icon.setContent(path); icon.getStyleClass().add("nav-icon");
        StackPane graphic = new StackPane(icon);
        graphic.setMinSize(22, 22); graphic.setPrefSize(22, 22); graphic.setMaxSize(22, 22);
        button.setGraphic(graphic); button.setContentDisplay(ContentDisplay.TOP);
        button.setGraphicTextGap(3); button.setAccessibleText(title);
        return button;
    }

    private void showRegister() {
        TextField name = input("mobileFullName", "Full name");
        TextField username = input("mobileUsername", "Username");
        TextField email = input("mobileRegistrationEmail", "Email address");
        TextField phone = input("mobilePhone", "Phone (optional)");
        PasswordField password = new PasswordField(); password.setId("mobileRegistrationPassword");
        PasswordField confirm = new PasswordField(); confirm.setId("mobilePasswordConfirm");
        Label status = label("", "error"); status.setId("mobileRegisterStatus");
        Button create = button("Create account", "mobileCreateAccount", "primary");
        Button back = button("Back to sign in", "mobileRegistrationBack", "secondary");
        back.setOnAction(e -> showLogin());
        create.setOnAction(e -> {
            if (name.getText().isBlank() || username.getText().isBlank() || !email.getText().matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
                status.setText("Enter your name, username, and a valid email address."); return;
            }
            if (password.getText().length() < 8 || password.getText().length() > 256
                    || !password.getText().matches("(?s).*[A-Za-z].*") || !password.getText().matches("(?s).*\\d.*")
                    || !password.getText().equals(confirm.getText())) {
                status.setText("Use 8–256 characters with letters and numbers. Both passwords must match."); return;
            }
            perform(service.register(name.getText(), username.getText(), email.getText(), phone.getText(), password.getText()),
                    status, "Creating account…", unused -> {
                        password.clear(); confirm.clear(); create.setDisable(true);
                        status.setText("Account created. Go back and sign in.");
                    }, false);
        });
        VBox content = card(label("Create your account", "page-title"), field("Full name", name),
                field("Username", username), field("Email", email), field("Phone (optional)", phone),
                field("Password", password), field("Confirm password", confirm),
                label("Use letters and numbers, with at least 8 characters.", "muted"), status, create, back);
        showContent(new VBox(new MobileAuthLayout(content))); backAction = this::showLogin;
    }

    private void showResetRequest(String address) {
        TextField email = input("mobileResetEmail", "Registered email address");
        if (address.contains("@")) email.setText(address);
        Label status = label("", "error"); status.setId("mobileResetStatus");
        Button send = button("Send verification code", "mobileSendResetCode", "primary");
        Button back = button("Back to sign in", "mobileResetBack", "secondary");
        back.setOnAction(e -> showLogin());
        send.setOnAction(e -> {
            String recipient = email.getText().strip();
            if (recipient.length() > 191 || !recipient.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) {
                status.setText("Enter the email address registered to your account."); return;
            }
            perform(service.requestPasswordReset(recipient), status, "Sending verification email...",
                    challenge -> showResetCode(recipient, challenge), false);
        });
        showContent(card(label("Forgot password?", "page-title"),
                label("Enter your registered email to receive a six-digit verification code.", "muted"),
                field("Email address", email), status, send, back));
        backAction = this::showLogin;
    }

    private void showResetCode(String email, String challenge) {
        TextField code = input("mobileResetCode", "Six-digit code");
        code.setTextFormatter(new TextFormatter<String>(change -> change.getControlNewText().matches("[0-9]{0,6}") ? change : null));
        Label status = label("", "error"); status.setId("mobileResetStatus");
        Button verify = button("Verify code", "mobileVerifyResetCode", "primary");
        Button restart = button("Request a new code", "mobileResetRestart", "secondary");
        restart.setOnAction(e -> showResetRequest(email));
        Button back = button("Back to sign in", "mobileResetBack", "secondary");
        back.setOnAction(e -> showLogin());
        verify.setOnAction(e -> {
            if (!code.getText().matches("[0-9]{6}")) { status.setText("Enter the six-digit code from your email."); return; }
            perform(service.verifyPasswordReset(challenge, code.getText()), status, "Verifying code...", result -> {
                switch (result.status()) {
                    case "OK" -> { code.clear(); showResetPassword(email, challenge, result.resetToken()); }
                    case "WRONG" -> { code.clear(); status.setText("Incorrect code. " + result.attemptsLeft() + " attempts remaining."); }
                    default -> {
                        code.clear(); verify.setDisable(true);
                        status.setText(result.status().equals("LOCKED")
                                ? "This code can no longer be used. Request a new code."
                                : "This code has expired or is no longer available. Request a new code.");
                    }
                }
            }, false);
        });
        showContent(card(label("Check your email", "page-title"),
                label("A code was sent to " + email + ". Check your inbox and spam folder. It expires after 10 minutes.", "muted"),
                field("Verification code", code), status, verify, restart, back));
        backAction = this::showLogin;
    }

    private void showResetPassword(String email, String challenge, String resetToken) {
        PasswordField password = new PasswordField(); password.setId("mobileResetPassword"); password.setMinWidth(0);
        PasswordField confirm = new PasswordField(); confirm.setId("mobileResetConfirm"); confirm.setMinWidth(0);
        Label status = label("", "error"); status.setId("mobileResetStatus");
        Button save = button("Reset password", "mobileFinishReset", "primary");
        Button restart = button("Request a new code", "mobileResetRestart", "secondary");
        restart.setOnAction(e -> { password.clear(); confirm.clear(); showResetRequest(email); });
        Button back = button("Back to sign in", "mobileResetBack", "secondary");
        back.setOnAction(e -> { password.clear(); confirm.clear(); showLogin(); });
        save.setOnAction(e -> {
            if (password.getText().isBlank() || password.getText().length() < 8 || password.getText().length() > 256) {
                status.setText("Use a password with 8 to 256 characters."); return;
            }
            if (!password.getText().equals(confirm.getText())) { status.setText("Passwords do not match."); return; }
            var operation = service.finishPasswordReset(challenge, resetToken, password.getText());
            password.clear(); confirm.clear();
            perform(operation, status, "Resetting password...", unused -> {
                service.signOut(); showLogin(email, "Password updated. Sign in with your new password.");
            }, false);
        });
        showContent(card(label("Choose a new password", "page-title"),
                label("Use 8 to 256 characters. This updates your password on both mobile and Windows.", "muted"),
                field("New password", password), field("Confirm new password", confirm), status, save, restart, back));
        backAction = this::showLogin;
    }

    private void refresh(Label status, Button trigger) {
        if (syncing) return;
        syncing = true; trigger.setDisable(true); status.setText(service.usesLocalStorage() ? "Syncing..." : "Refreshing...");
        int request = requestVersion;
        int session = sessionVersion;
        service.refresh().whenComplete((snapshot, failure) -> Platform.runLater(() -> {
            syncing = false; trigger.setDisable(false);
            if (session != sessionVersion) return;
            if (failure != null && unwrap(failure) instanceof ApiBookService.ApiFailure api && api.expired()) {
                service.signOut(); book = null; showLogin("", api.getMessage()); return;
            }
            if (request != requestVersion) {
                if (book != null) {
                    Button visible = (Button)lookup("#mobileRefresh"); if (visible != null) visible.setDisable(false);
                    Label badge = (Label)lookup("#mobileSyncStatus"); if (badge != null) badge.setText(service.syncStatus());
                    if (failure == null) { book = snapshot; if (dataPage && currentPage != null) currentPage.run(); }
                }
                return;
            }
            if (failure != null) {
                Throwable cause = unwrap(failure);
                if (cause instanceof ApiBookService.ApiFailure api && api.expired()) {
                    service.signOut(); book = null; showLogin("", api.getMessage()); return;
                }
                status.setText(failureMessage(failure));
                if (service.hasSyncConflict()) showSyncReview();
                return;
            }
            book = snapshot;
            if (currentPage != null) currentPage.run(); else showHome();
        }));
    }

    private void showAdmin() {
        if (!service.isAdmin()) return;
        dataPage = false;
        currentPage = this::showAdmin;
        showHeader("Admin console"); showNavigation(null);
        for (Node node : ((HBox)getBottom()).getChildren()) {
            node.getStyleClass().remove("nav-selected");
            if (!node.getStyleClass().contains("nav-button")) node.getStyleClass().add("nav-button");
        }
        MobileAdminPane pane = new MobileAdminPane(service, failure -> {
            if (failure instanceof ApiBookService.ApiFailure api && api.expired()) {
                service.signOut(); book = null; showLogin("", api.getMessage());
            } else { showHome(); Label status = (Label)lookup("#mobileSyncStatus"); if (status != null) status.setText(failureMessage(failure)); }
        }, locked -> {
            if (getTop() != null) getTop().setDisable(locked);
            if (getBottom() != null) getBottom().setDisable(locked);
            backAction = locked ? null : this::showHome;
        });
        showContent(pane); adminPane = pane; backAction = this::showHome;
    }

    private void showSyncReview() {
        dataPage = false;
        Label status = label("Loading cloud books for comparison...", "muted");
        VBox differences = new VBox(10);
        Button back = button("Back", "mobileSyncReviewBack", "secondary"); back.setOnAction(e -> showHome());
        VBox content = card(label("Review sync conflict", "page-title"),
                label("Another device changed your cloud books. Your local changes are still saved. Review the differences before applying your edits over the cloud version.", "muted"), status, differences, back);
        showContent(content); int request = requestVersion;
        service.reviewSync().whenComplete((review, failure) -> Platform.runLater(() -> {
            if (request != requestVersion) return;
            if (failure != null) { status.setText(failureMessage(failure)); return; }
            status.setText(review.pending() + " pending changes. New cloud entries are kept. Your edits take precedence for entries you changed.");
            java.util.Map<String, BookSnapshot.Entry> remote = new java.util.LinkedHashMap<>();
            review.cloud().entries().forEach(e -> remote.put(e.number(), e));
            for (BookSnapshot.Entry entry : review.local().entries()) {
                BookSnapshot.Entry cloud = remote.remove(entry.number());
                if (!entry.equals(cloud)) differences.getChildren().add(card(label(entry.number(), "section-title"),
                        label("On this device: " + describe(entry), "muted"), label("In cloud: " + (cloud == null ? "No matching entry" : describe(cloud)), "muted")));
            }
            for (BookSnapshot.Entry cloud : remote.values()) differences.getChildren().add(card(label(cloud.number(), "section-title"),
                    label("In cloud: " + describe(cloud), "muted"), label("No matching entry in the local view.", "muted")));
            Button apply = button("Keep my edits over this cloud version", "mobileResolveSync", "primary");
            apply.setOnAction(e -> perform(service.resolveSync(review), status, "Saving reviewed changes...", snapshot -> {
                book = snapshot; showHome();
            }, false));
            content.getChildren().add(content.getChildren().size() - 1, apply);
            content.getChildren().add(label("After reviewing, press Sync to upload. If a cloud entry was deleted, automatic conflict resolution will pause to preserve your local data.", "small"));
        }));
    }
    private String describe(BookSnapshot.Entry entry) {
        return entry.date() + " - " + entry.description() + " - " + entry.debitAccount() + " / " + entry.creditAccount() + " - " + money(entry.amount());
    }

    private void showEntryForm(BookSnapshot.Entry original) {
        dataPage = false;
        showHeader(original == null ? "New entry" : "Edit entry"); showNavigation("mobileJournal");
        Node sync = lookup("#mobileRefresh"); if (sync != null) sync.setDisable(true);
        DatePicker date = new DatePicker(original == null ? LocalDate.now() : original.date());
        date.setId("mobileEntryDate"); date.setEditable(false); date.setMaxWidth(Double.MAX_VALUE);
        TextField description = input("mobileEntryText", "Description");
        TextField amount = input("mobileEntryAmount", "0.00");
        ComboBox<BookSnapshot.Account> debit = new ComboBox<>(), credit = new ComboBox<>();
        debit.setId("mobileDebitAccount"); credit.setId("mobileCreditAccount");
        debit.setMaxWidth(Double.MAX_VALUE); credit.setMaxWidth(Double.MAX_VALUE);
        debit.setMinWidth(0); credit.setMinWidth(0); debit.setPromptText("Choose debit account"); credit.setPromptText("Choose credit account");
        for (BookSnapshot.Account account : book.accounts()) {
            if (account.active() || original != null && original.debitAccount().equals(account.name())) debit.getItems().add(account);
            if (account.active() || original != null && original.creditAccount().equals(account.name())) credit.getItems().add(account);
        }
        CheckBox adjustment = new CheckBox("Adjusting entry"); adjustment.setId("mobileAdjustment");
        if (original != null) {
            description.setText(original.description()); amount.setText(original.amount().toPlainString());
            debit.getItems().stream().filter(a -> a.name().equals(original.debitAccount())).findFirst().ifPresent(debit::setValue);
            credit.getItems().stream().filter(a -> a.name().equals(original.creditAccount())).findFirst().ifPresent(credit::setValue);
            adjustment.setSelected(original.number().startsWith("AJ-")); adjustment.setDisable(true);
        }
        Label status = label("", "error"); status.setId("mobileSaveStatus");
        Button save = button("Save entry", "mobileSaveEntry", "primary");
        Button back = button("Back to journal", "mobileFormBack", "secondary"); back.setOnAction(e -> showJournal());
        save.setOnAction(e -> {
            BigDecimal value;
            try {
                if (!amount.getText().strip().matches("[0-9]{1,16}(\\.[0-9]{1,2})?")) throw new NumberFormatException();
                value = new BigDecimal(amount.getText().strip());
                if (value.signum() <= 0) throw new NumberFormatException();
            } catch (NumberFormatException invalid) { status.setText("Enter a positive amount with up to two decimal places."); return; }
            if (date.getValue() == null || description.getText().isBlank() || description.getText().length() > 500
                    || debit.getValue() == null || credit.getValue() == null || debit.getValue().equals(credit.getValue())) {
                status.setText("Choose a date, add a description (up to 500 characters), and select two different accounts."); return;
            }
            BookSnapshot.Entry draft = new BookSnapshot.Entry(original == null ? (adjustment.isSelected() ? "AJ-NEW" : "JE-NEW") : original.number(),
                    date.getValue(), description.getText().strip(), debit.getValue().name(), credit.getValue().name(), value);
            perform(service.save(draft, original != null), status, "Saving…", saved -> {
                List<BookSnapshot.Entry> entries = new ArrayList<>(book.entries());
                entries.removeIf(item -> item.number().equals(saved.number())); entries.add(0, saved);
                entries.sort(java.util.Comparator.comparing(BookSnapshot.Entry::date).reversed());
                book = new BookSnapshot(book.displayName(), entries, book.accounts()); showEntry(saved, true);
            }, true);
        });
        showContent(card(label(original == null ? "Record a transaction" : original.number(), "page-title"),
                field("Date", date), field("Description", description), field("Amount", amount),
                field("Debit account", debit), field("Credit account", credit), adjustment, status, save, back));
        backAction = this::showJournal;
    }

    private void showDelete(BookSnapshot.Entry entry) {
        dataPage = false;
        Node sync = lookup("#mobileRefresh"); if (sync != null) sync.setDisable(true);
        Label status = label("", "error"); status.setId("mobileDeleteStatus");
        Button confirm = button("Delete this entry", "mobileConfirmDelete", "primary");
        Button cancel = button("Keep entry", "mobileCancelDelete", "secondary"); cancel.setOnAction(e -> showEntry(entry, true));
        confirm.setOnAction(e -> perform(service.delete(entry), status, "Deleting…", unused -> {
            book = new BookSnapshot(book.displayName(), book.entries().stream().filter(item -> !item.number().equals(entry.number())).toList(), book.accounts());
            showJournal();
        }, true));
        showContent(card(label("Delete " + entry.number() + "?", "page-title"), label(entry.description(), "section-title"),
                label(service.usesLocalStorage() ? "This removes the entry locally. Press Sync to apply the deletion to your cloud books."
                        : "This permanently removes the transaction from your online books, including on Windows.", "muted"), status, confirm, cancel));
        backAction = () -> showEntry(entry, true);
    }

    private void showAccounts() {
        dataPage = true;
        currentPage = this::showAccounts;
        showHeader("Chart of accounts"); showNavigation("mobileAccounts");
        VBox content = new VBox(12, label("Accounts and ledgers", "page-title"));
        for (BookSnapshot.Account account : book.accounts()) {
            Button open = button(account + "\n" + account.type() + " · " + (account.active() ? "Active" : "Inactive")
                    + "\nBalance: " + money(book.normalBalance(account)) + " (" + account.normalBalance() + " normal)", "account-" + account.number(), "secondary");
            open.setOnAction(e -> showLedger(account)); content.getChildren().add(open);
        }
        if (book.accounts().isEmpty()) content.getChildren().add(label("No accounts available. Refresh your books.", "muted"));
        showContent(content); backAction = this::showHome;
    }

    private void showLedger(BookSnapshot.Account account) {
        dataPage = true;
        currentPage = () -> showLedger(account);
        showHeader("General ledger"); showNavigation("mobileAccounts");
        Button back = button("Back to accounts", "mobileLedgerBack", "secondary"); back.setOnAction(e -> showAccounts());
        VBox content = new VBox(12, back, label(account.toString(), "page-title"),
                metric("Balance (" + account.normalBalance() + " normal)", money(book.normalBalance(account))));
        var entries = book.entries().stream().filter(e -> account.name().equals(e.debitAccount()) || account.name().equals(e.creditAccount())).toList();
        for (BookSnapshot.Entry entry : entries) content.getChildren().add(card(
                label((account.name().equals(entry.debitAccount()) ? "Debit " : "Credit ") + money(entry.amount()), "section-title"), entryRow(entry, true)));
        if (entries.isEmpty()) content.getChildren().add(label("No postings for this account.", "muted"));
        showContent(content); backAction = this::showAccounts;
    }

    private void showReports() {
        dataPage = true;
        currentPage = this::showReports;
        showHeader("Reports"); showNavigation("mobileReports");
        BigDecimal revenue = book.typeBalance("Revenue"), expense = book.typeBalance("Expense"), profit = revenue.subtract(expense);
        BigDecimal assets = book.typeBalance("Asset"), liabilities = book.typeBalance("Liability"), equity = book.typeBalance("Equity");
        VBox trial = card(label("Trial balance", "section-title"));
        BigDecimal debits = BigDecimal.ZERO, credits = BigDecimal.ZERO;
        for (BookSnapshot.Account account : book.accounts()) {
            BigDecimal balance = book.debitNet(account.name());
            if (balance.signum() >= 0) debits = debits.add(balance); else credits = credits.subtract(balance);
            trial.getChildren().add(label(account.name() + ": " + money(balance.abs()) + (balance.signum() < 0 ? " Cr" : " Dr"), "small"));
        }
        trial.getChildren().addAll(label("Debits: " + money(debits), "section-title"), label("Credits: " + money(credits), "section-title"));
        showContent(new VBox(14, label("Accounting reports", "page-title"),
                label("All recorded dates · Includes adjusting entries · Refresh for the latest saved records.", "muted"),
                card(label("Income statement", "section-title"), label("Revenue: " + money(revenue), "muted"),
                        label("Expenses: " + money(expense), "muted"), label("Net income: " + money(profit), "metric-value")),
                card(label("Financial position", "section-title"), label("Assets: " + money(assets), "muted"),
                        label("Liabilities: " + money(liabilities), "muted"), label("Equity before current earnings: " + money(equity), "muted"),
                        label("Equity including current earnings: " + money(equity.add(profit)), "muted")), trial));
        backAction = this::showHome;
    }

    private <T> void perform(CompletionStage<T> operation, Label status, String pending, Consumer<T> success, boolean mutation) {
        int request = ++requestVersion; status.setText(pending); setDisable(true);
        operation.whenComplete((result, failure) -> Platform.runLater(() -> {
            setDisable(false);
            if (request != requestVersion) return;
            if (failure == null) { success.accept(result); return; }
            Throwable cause = unwrap(failure);
            if (cause instanceof ApiBookService.ApiFailure api && api.expired()) {
                service.signOut(); book = null; showLogin("", api.getMessage()); return;
            }
            if (mutation) {
                // A lost response does not prove a write failed. Force a refresh before another write.
                Button reload = button("Refresh saved books", "mobileRecoverWrite", "primary");
                Label explanation = label(failureMessage(failure) + " Refresh to check whether the change was saved before making another change.", "error");
                reload.setOnAction(e -> refresh(explanation, reload));
                setBottom(null); setTop(null);
                showContent(card(label("Check your saved records", "page-title"), explanation, reload));
            } else status.setText(failureMessage(failure));
        }));
    }

    private static Throwable unwrap(Throwable failure) {
        while ((failure instanceof java.util.concurrent.CompletionException || failure instanceof java.util.concurrent.ExecutionException) && failure.getCause() != null)
            failure = failure.getCause();
        return failure;
    }

    private static String failureMessage(Throwable failure) {
        Throwable cause = unwrap(failure);
        return cause instanceof ApiBookService.ApiFailure || cause instanceof IllegalArgumentException
                ? cause.getMessage() : "Could not complete the request. Check your connection and try again.";
    }

    private static TextField input(String id, String prompt) {
        TextField field = new TextField(); field.setId(id); field.setPromptText(prompt); field.setMinWidth(0); return field;
    }

    private Button entryRow(BookSnapshot.Entry entry, boolean fromJournal) {
        Label title = label(entry.description(), "entry-title");
        Label date = label(entry.date().format(dateFormat) + " · " + entry.number(), "small");
        VBox words = new VBox(4, title, date); words.setMinWidth(0); HBox.setHgrow(words, Priority.ALWAYS);
        Label amount = label(money(entry.amount()), "entry-amount"); amount.setMinWidth(Region.USE_PREF_SIZE);
        VBox trailing = new VBox(4, amount, label("›", "muted")); trailing.setAlignment(Pos.CENTER_RIGHT);
        HBox graphic = new HBox(12, words, trailing); graphic.setAlignment(Pos.CENTER_LEFT);
        Button button = button("", "entry-" + entry.number(), "entry-row"); button.setGraphic(graphic); button.setMinWidth(0);
        graphic.prefWidthProperty().bind(button.widthProperty().subtract(24));
        button.prefHeightProperty().bind(Bindings.createDoubleBinding(
                () -> Math.max(76, graphic.prefHeight(Math.max(1, button.getWidth() - 24)) + 24), button.widthProperty()));
        button.setMinHeight(Region.USE_PREF_SIZE);
        button.setAccessibleText(entry.description() + ", " + money(entry.amount()) + ", " + entry.number());
        button.setOnAction(event -> showEntry(entry, fromJournal)); return button;
    }

    private void arrangeMetrics(GridPane grid, List<VBox> cards, double width) {
        int columns = width >= 560 ? 2 : 1;
        if (Integer.valueOf(columns).equals(grid.getProperties().put("columns", columns))) return;
        grid.getColumnConstraints().clear(); grid.getChildren().setAll(cards);
        for (int i = 0; i < columns; i++) {
            ColumnConstraints column = new ColumnConstraints(); column.setPercentWidth(100.0 / columns); column.setMinWidth(0);
            grid.getColumnConstraints().add(column);
        }
        for (int i = 0; i < cards.size(); i++) { GridPane.setColumnIndex(cards.get(i), i % columns); GridPane.setRowIndex(cards.get(i), i / columns); }
    }

    private VBox metric(String title, String value) { return card(label(title, "muted"), label(value, "metric-value")); }
    private String money(BigDecimal amount) { return currency.format(amount); }
    private static VBox card(Node... nodes) {
        VBox box = new VBox(12, nodes); box.setMinWidth(0); box.getStyleClass().add("card"); return box;
    }
    private static VBox field(String title, Node input) { return new VBox(7, label(title, "field-label"), input); }
    private static Label label(String text, String style) {
        Label label = new Label(text); label.getStyleClass().add(style); label.setWrapText(true);
        label.setMinWidth(0); label.setMinHeight(Region.USE_PREF_SIZE); return label;
    }
    private static Button button(String text, String id, String style) {
        Button button = new Button(text); button.setId(id); button.getStyleClass().add(style);
        button.setMaxWidth(Double.MAX_VALUE); button.setWrapText(true); return button;
    }
    private static HBox row(Node left, Node right) {
        Region spacer = new Region(); HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox row = new HBox(8, left, spacer, right); row.setAlignment(Pos.CENTER_LEFT); return row;
    }
}

