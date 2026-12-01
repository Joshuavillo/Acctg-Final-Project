package com.balansync.mobile;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;

public final class MobileApp extends Application {
    private BookService service;
    @Override public void start(Stage stage) {
        boolean demo = getParameters().getRaw().contains("--demo");
        service = demo ? new DemoBookService() : new ApiBookService(ApiBookService.DEFAULT_URL);
        MobileShell shell = new MobileShell(service);
        stage.setScene(new Scene(shell, 420, 820));
        stage.setTitle(demo ? "BalanSync · Demo" : "BalanSync");
        stage.getIcons().add(new javafx.scene.image.Image(getClass().getResourceAsStream("balansync.png")));
        stage.setMinWidth(320); stage.setMinHeight(520);
        stage.show();
    }

    @Override public void stop() {
        if (service instanceof ApiBookService api) api.close(); else if (service != null) service.signOut();
    }

    public static void main(String[] args) { launch(args); }
}

