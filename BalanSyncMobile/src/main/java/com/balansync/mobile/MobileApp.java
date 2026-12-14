package com.balansync.mobile;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;

public final class MobileApp extends Application {
    private BookService service;
    @Override public void start(Stage stage) throws Exception {
        boolean demo = getParameters().getRaw().contains("--demo");
        service = demo ? new DemoBookService() : new OfflineBookService(new ApiBookService(ApiBookService.DEFAULT_URL), storage());
        MobileShell shell = new MobileShell(service);
        stage.setScene(new Scene(shell, 420, 820));
        stage.setTitle(demo ? "BalanSync · Demo" : "BalanSync");
        stage.getIcons().add(new javafx.scene.image.Image(getClass().getResourceAsStream("balansync.png")));
        stage.setMinWidth(320); stage.setMinHeight(520);
        stage.show();
    }

    @Override public void stop() {
        if (service instanceof OfflineBookService local) local.close();
        else if (service instanceof ApiBookService api) api.close(); else if (service != null) service.signOut();
    }

    private static java.nio.file.Path storage() {
        boolean mobile = com.gluonhq.attach.util.Platform.isAndroid() || com.gluonhq.attach.util.Platform.isIOS();
        java.nio.file.Path folder = mobile
                ? com.gluonhq.attach.storage.StorageService.create().flatMap(com.gluonhq.attach.storage.StorageService::getPrivateStorage)
                    .orElseThrow(() -> new IllegalStateException("Private device storage is unavailable.")).toPath().resolve("offline")
                : java.nio.file.Path.of(System.getProperty("user.home"), ".balansync", "mobile-offline");
        if (com.gluonhq.attach.util.Platform.isAndroid()) {
            // Android's packaged library directory is executable; private data directories are not.
            for (String directory : System.getProperty("java.library.path", "").split(java.io.File.pathSeparator)) {
                if (java.nio.file.Files.isRegularFile(java.nio.file.Path.of(directory, "libsqlitejdbc.so"))) {
                    System.setProperty("org.sqlite.lib.path", directory); System.setProperty("org.sqlite.lib.name", "libsqlitejdbc.so"); break;
                }
            }
            // Some Gluon launchers do not expose the app library path as a JVM property.
            if (System.getProperty("org.sqlite.lib.path") == null) {
                try (var mappings = java.nio.file.Files.lines(java.nio.file.Path.of("/proc/self/maps"))) {
                    mappings.filter(line -> line.endsWith("/libsubstrate.so")).findFirst().ifPresent(line -> {
                        String path = line.substring(line.indexOf('/'));
                        java.nio.file.Path directory = java.nio.file.Path.of(path).getParent();
                        if (java.nio.file.Files.isRegularFile(directory.resolve("libsqlitejdbc.so"))) {
                            System.setProperty("org.sqlite.lib.path", directory.toString());
                            System.setProperty("org.sqlite.lib.name", "libsqlitejdbc.so");
                        }
                    });
                } catch (java.io.IOException ignored) { }
            }
            if (System.getProperty("org.sqlite.lib.path") == null)
                throw new IllegalStateException("This Android build is missing its encrypted SQLite library.");
        }
        return folder;
    }

    public static void main(String[] args) { launch(args); }
}

