package com.balansync.mobile;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.shape.SVGPath;

/** Persistent admin navigation; only data cards enter a loading state. No offline admin cache. */
final class MobileAdminPane extends VBox {
    private final BookService service;
    private final Consumer<Throwable> denied;
    private final Consumer<Boolean> mutationLock;
    private final VBox section = new VBox(8);
    private final HBox navigation = new HBox(4);
    private int generation;
    private boolean active = true, mutating;

    MobileAdminPane(BookService service, Consumer<Throwable> denied, Consumer<Boolean> mutationLock) {
        super(14); this.service = service; this.denied = denied; this.mutationLock = mutationLock;
        setMinWidth(0); setId("mobileAdminConsole");
        navigation.getStyleClass().add("admin-navigation");
        for (String name : List.of("Overview", "Users", "Activity logs", "System status")) {
            String label = switch (name) {
                case "Activity logs" -> "Activity";
                case "System status" -> "Status";
                default -> name;
            };
            Button tab = button(label, "admin" + name.replace(" ", ""), "admin-tab");
            tab.setUserData(name);
            tab.setAccessibleText(name);
            tab.setTooltip(new Tooltip(name));
            tab.setWrapText(false);
            tab.setMinWidth(0);
            tab.setPrefWidth(1);
            tab.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(tab, Priority.ALWAYS);
            tab.setOnAction(e -> show(name)); navigation.getChildren().add(tab);
        }
        Region accent = new Region();
        accent.getStyleClass().add("admin-intro-accent");
        accent.setMinSize(3, 54); accent.setPrefSize(3, 54); accent.setMaxSize(3, 54);
        VBox introText = new VBox(5, text("ADMIN CONSOLE", "admin-kicker"),
                text("Manage your workspace", "page-title"),
                text("Review access, activity, and service health.", "muted"));
        HBox intro = new HBox(14, accent, introText);
        intro.setAlignment(Pos.CENTER_LEFT); HBox.setHgrow(introText, Priority.ALWAYS);
        intro.getStyleClass().add("admin-intro");
        getChildren().addAll(intro, navigation, section); show("Overview");
    }
    void dispose() { active = false; ++generation; }
    private void show(String name) {
        if (mutating) return;
        ++generation;
        for (Node node : navigation.getChildren()) {
            node.getStyleClass().remove("admin-tab-selected");
            if (name.equals(((Button)node).getUserData())) node.getStyleClass().add("admin-tab-selected");
        }
        section.getChildren().clear();
        if (name.equals("Users") || name.equals("Activity logs")) paged(name.equals("Users"));
        else overview(name.equals("System status"));
    }
    private HBox sectionHeading(String title, String subtitle, Button refresh) {
        Label heading = text(title, "page-title");
        heading.setId("adminSectionTitle");
        Label description = text(subtitle, "muted");
        description.setId("adminSectionSubtitle");
        VBox copy = new VBox(4, heading, description);
        copy.setMinWidth(0);
        HBox row = new HBox(12, copy, refresh);
        row.setId("adminSectionHeading");
        row.setAlignment(Pos.TOP_LEFT);
        HBox.setHgrow(copy, Priority.ALWAYS);
        return row;
    }
    private final class DataArea extends VBox {
        final ProgressIndicator progress = new ProgressIndicator();
        final Label status = text("", "small");
        final VBox rows = new VBox(8);
        int request;
        boolean busy, fresh;
        DataArea(String title) {
            super(8); setMinWidth(0); getStyleClass().addAll("card", "admin-data-area");
            progress.setPrefSize(18,18); progress.setMinSize(18,18); progress.setMaxSize(18,18);
            progress.setVisible(false);
            HBox rail = new HBox(8, progress, status); rail.setAlignment(Pos.CENTER_LEFT);
            rows.setMinWidth(0); rows.setId("adminDataRows");
            getChildren().addAll(text(title, "section-title"), rail, rows);
        }
        void load(String path, Consumer<JsonNode> render, Runnable controls) {
            if (busy) return;
            int view = generation, current = ++request;
            busy = true; fresh = false; progress.setVisible(true); status.setText("Refreshing data..."); controls.run();
            service.admin("GET", path, null).whenComplete((data, error) -> Platform.runLater(() -> {
                if (!active || view != generation || current != request) return;
                busy = false; progress.setVisible(false);
                if (error != null) {
                    Throwable cause = cause(error);
                    if (cause instanceof ApiBookService.ApiFailure api && (api.expired() || api.status() == 403)) {
                        rows.getChildren().clear(); dispose(); denied.accept(cause); return;
                    }
                    status.setText("Refresh failed. Previous data is shown. " + message(cause)); controls.run(); return;
                }
                fresh = true; render.accept(data);
                status.setText("Updated " + java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")));
                controls.run();
            }));
        }
    }
    private void overview(boolean system) {
        DataArea area = new DataArea(system ? "Cloud connection" : "Workspace totals");
        Button refresh = refreshButton();
        Runnable load = () -> area.load("/admin/overview", data -> {
            area.rows.getChildren().clear();
            if (system) {
                area.rows.getChildren().addAll(value("Database", data.path("database").asText()),
                        value("Server time", data.path("serverTime").asText()), value("Acknowledged sync operations", data.path("syncReceipts").asText()),
                        value("Failed activity in 24 hours", data.path("failures24h").asText()));
            } else {
                GridPane grid = new GridPane(); grid.setHgap(8); grid.setVgap(8);
                String[] keys = {"users", "sessions", "newUsers7d", "suspended", "admins", "entries"};
                String[] names = {"Total users", "Active sessions", "New users this week", "Suspended users", "Administrators", "Journal entries"};
                for (int i = 0; i < keys.length; i++) grid.add(value(names[i], data.path(keys[i]).asText()), i % 2, i / 2);
                for (int i = 0; i < 2; i++) { ColumnConstraints col = new ColumnConstraints(); col.setPercentWidth(50); col.setMinWidth(0); grid.getColumnConstraints().add(col); }
                Label recentActivity = text("Recent activity", "section-title");
                recentActivity.setId("adminRecentActivity");
                area.rows.getChildren().addAll(grid, recentActivity);
                for (JsonNode event : data.path("recentEvents")) area.rows.getChildren().add(event(event));
                if (data.path("recentEvents").isEmpty()) area.rows.getChildren().add(text("No activity recorded yet.", "muted"));
            }
        }, () -> refresh.setDisable(area.busy));
        refresh.setOnAction(e -> load.run());
        section.getChildren().setAll(sectionHeading(system ? "System status" : "Admin overview",
                system ? "Live cloud service information." : "Users, activity, and your cloud workspace.", refresh), area);
        load.run();
    }
    private void paged(boolean users) {
        TextField search = new TextField(); search.setId("adminSearch"); search.setPromptText(users ? "Search name, username, or email" : "Search action, actor, or target"); search.setMinWidth(0);
        search.setTextFormatter(new TextFormatter<String>(c -> c.getControlNewText().length() <= 100 ? c : null));
        ComboBox<String> filter = new ComboBox<>(); filter.setId("adminFilter");
        filter.getItems().addAll(users ? List.of("ALL", "ACTIVE", "SUSPENDED", "ADMIN") : List.of("ALL", "SUCCESS", "FAILED")); filter.setValue("ALL");
        filter.setMaxWidth(Double.MAX_VALUE);
        Button find = button("Search", "adminSearchApply", "secondary");
        Button refresh = refreshButton();
        Button previous = button("Previous", "adminPrevious", "secondary"), next = button("Next", "adminNext", "secondary");
        Label pageLabel = text("", "small");
        FlowPane paging = new FlowPane(8, 8, previous, next, pageLabel);
        DataArea area = new DataArea(users ? "Registered users" : "Activity log");
        int[] page = {0}, loadedPage = {-1}; long[] total = {0}; int[] pageSize = {50};
        String[] appliedSearch = {""}, appliedFilter = {"ALL"};
        Runnable controls = () -> {
            find.setDisable(area.busy); refresh.setDisable(area.busy); previous.setDisable(area.busy || page[0] == 0);
            next.setDisable(area.busy || !area.fresh || (page[0] + 1L) * pageSize[0] >= total[0]);
            for (Node node : area.rows.lookupAll(".admin-user-action")) node.setDisable(!area.fresh || area.busy);
        };
        Runnable load = () -> {
            String path = "/admin/" + (users ? "users" : "logs") + "?search=" + URLEncoder.encode(appliedSearch[0], StandardCharsets.UTF_8)
                    + (users ? "&status=" : "&outcome=") + appliedFilter[0] + "&page=" + page[0];
            area.load(path, data -> {
                loadedPage[0] = page[0]; total[0] = data.path("total").asLong(); pageSize[0] = Math.max(1, data.path("pageSize").asInt(50));
                area.rows.getChildren().clear();
                for (JsonNode item : data.path("items")) area.rows.getChildren().add(users ? user(item, area) : event(item));
                if (data.path("items").isEmpty()) area.rows.getChildren().add(text("No matching records.", "muted"));
                pageLabel.setText("Page " + (loadedPage[0] + 1) + " - " + total[0] + " records");
            }, controls);
        };
        find.setOnAction(e -> { page[0] = 0; appliedSearch[0] = search.getText().strip(); appliedFilter[0] = filter.getValue(); load.run(); });
        refresh.setOnAction(e -> load.run());
        search.setOnAction(e -> find.fire());
        previous.setOnAction(e -> { page[0] = Math.max(0, page[0] - 1); load.run(); });
        next.setOnAction(e -> { page[0]++; load.run(); });
        section.getChildren().setAll(sectionHeading(users ? "Users" : "Activity logs",
                users ? "Manage user access and account status." : "Review account and administrator activity.", refresh),
                search, filter, find, area, paging);
        load.run();
    }
    private static Button refreshButton() {
        Button refresh = button("Refresh", "adminRefresh", "secondary");
        refresh.setWrapText(false);
        SVGPath icon = new SVGPath();
        icon.setContent("M20 11 A8 8 0 0 0 6 5 L4 7 M4 3 V7 H8 M4 13 A8 8 0 0 0 18 19 L20 17 M20 21 V17 H16");
        icon.getStyleClass().add("admin-refresh-icon");
        StackPane graphic = new StackPane(icon);
        graphic.setMinSize(20, 20); graphic.setPrefSize(20, 20); graphic.setMaxSize(20, 20);
        refresh.setGraphic(graphic); refresh.setGraphicTextGap(8);
        refresh.getStyleClass().add("admin-refresh");
        return refresh;
    }
    private VBox user(JsonNode user, DataArea area) {
        VBox card = value(user.path("fullName").asText(), user.path("username").asText());
        card.getChildren().addAll(text(user.path("email").asText(), "muted"),
                text(user.path("role").asText() + " - " + (user.path("suspended").asBoolean() ? "Suspended" : "Active"), "demo-badge"),
                text(user.path("entries").asLong() + " entries - " + user.path("sessions").asLong() + " sessions", "small"));
        if (!"ADMIN".equals(user.path("role").asText())) {
            Button access = button(user.path("suspended").asBoolean() ? "Reactivate" : "Suspend", "adminAccess-" + user.path("id").asLong(), "secondary");
            Button revoke = button("Revoke sessions", "adminRevoke-" + user.path("id").asLong(), "secondary");
            access.getStyleClass().add("admin-user-action"); revoke.getStyleClass().add("admin-user-action");
            access.setOnAction(e -> { if (area.fresh && !area.busy) confirm(user, false); });
            revoke.setOnAction(e -> { if (area.fresh && !area.busy) confirm(user, true); });
            card.getChildren().add(new FlowPane(8, 8, access, revoke));
        }
        return card;
    }
    private void confirm(JsonNode user, boolean revoke) {
        ++generation;
        boolean suspend = !user.path("suspended").asBoolean();
        String title = revoke ? "Revoke sessions" : suspend ? "Suspend user" : "Reactivate user";
        TextField reason = new TextField(); reason.setId("adminActionReason"); reason.setPromptText("Reason for this action");
        reason.setTextFormatter(new TextFormatter<String>(c -> c.getControlNewText().length() <= 400 ? c : null));
        Label status = text("", "error");
        Button confirm = button(title, "adminConfirmAction", "primary"), cancel = button("Cancel", "adminCancelAction", "secondary");
        cancel.setOnAction(e -> show("Users"));
        confirm.setOnAction(e -> {
            if (reason.getText().isBlank()) { status.setText("Enter a reason for the audit log."); return; }
            int version = generation; mutating = true; mutationLock.accept(true); navigation.setDisable(true);
            confirm.setDisable(true); cancel.setDisable(true); reason.setDisable(true); status.setText("Saving action...");
            var body = JsonNodeFactory.instance.objectNode().put("reason", reason.getText().strip());
            if (!revoke) body.put("suspended", suspend);
            service.admin(revoke ? "POST" : "PUT", "/admin/users/" + user.path("id").asLong() + (revoke ? "/revoke-sessions" : "/access"), body)
                .whenComplete((data, error) -> Platform.runLater(() -> {
                    mutating = false; mutationLock.accept(false); navigation.setDisable(false);
                    if (!active || version != generation) return;
                    if (error == null) { show("Users"); return; }
                    Throwable failure = cause(error);
                    if (failure instanceof ApiBookService.ApiFailure api && (api.expired() || api.status() == 403)) { dispose(); denied.accept(failure); return; }
                    status.setText(message(failure) + " Refresh Users and check the activity log before trying again.");
                    cancel.setText("Back to Users"); cancel.setDisable(false);
                }));
        });
        section.getChildren().setAll(text(title, "page-title"), text(user.path("username").asText(), "section-title"),
                text(revoke || suspend ? "This signs the user out of their online sessions. Confirm the account and enter a reason." : "This restores online access to the account.", "muted"), reason, status, confirm, cancel);
    }
    private static VBox event(JsonNode event) {
        VBox box = value(event.path("action").asText(), event.path("outcome").asText());
        box.getChildren().addAll(text(event.path("actor").asText() + " → " + event.path("target").asText(), "small"),
                text(event.path("occurredAt").asText(), "small"), text(event.path("detail").asText(), "muted")); return box;
    }
    private static VBox value(String name, String value) {
        VBox box = new VBox(6, text(name, "muted"), text(value, "section-title")); box.setMinWidth(0); box.getStyleClass().add("admin-value"); return box;
    }
    private static Label text(String value, String style) {
        Label label = new Label(value); label.setWrapText(true); label.setMinWidth(0); label.setMinHeight(Region.USE_PREF_SIZE); label.getStyleClass().add(style); return label;
    }
    private static Button button(String label, String id, String style) {
        Button button = new Button(label); button.setId(id); button.getStyleClass().add(style); button.setWrapText(true); return button;
    }
    private static Throwable cause(Throwable error) {
        while (error.getCause() != null && (error instanceof java.util.concurrent.CompletionException || error instanceof java.util.concurrent.ExecutionException)) error = error.getCause();
        return error;
    }
    private static String message(Throwable error) {
        return error instanceof ApiBookService.ApiFailure ? error.getMessage() : "Could not complete the request. Check your connection.";
    }
}
