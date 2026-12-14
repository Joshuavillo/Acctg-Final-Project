package com.balansync.mobile;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.sql.*;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteOpenMode;
import org.sqlite.mc.SQLiteMCSqlCipherConfig;

/** Password-encrypted SQLite; snapshot and outbox are committed as one transaction. */
final class LocalBookStore implements AutoCloseable {
    static final ObjectMapper JSON = new ObjectMapper()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private final Connection db;
    private final FileChannel lockChannel;
    private final java.nio.channels.FileLock lock;

    static Path account(Path folder, long userId) throws Exception {
        if (userId <= 0) throw new IllegalArgumentException("Invalid account.");
        return folder.resolve(hash("account:" + userId));
    }
    static Path find(Path folder, String identifier) throws Exception {
        Path index = folder.resolve(hash(identifier.strip().toLowerCase(Locale.ROOT)) + ".index");
        if (!Files.isRegularFile(index)) return null;
        String name = Files.readString(index);
        if (!name.matches("[a-f0-9]{64}")) throw new IllegalStateException("Invalid saved account index.");
        Path file = folder.resolve(name);
        if (!Files.isRegularFile(Path.of(file + ".sqlite"))) throw new IllegalStateException("Saved database is missing. Restore its backup before continuing.");
        return file;
    }
    static void alias(Path folder, String identifier, Path account) throws Exception {
        if (!identifier.isBlank()) atomic(folder.resolve(hash(identifier.strip().toLowerCase(Locale.ROOT)) + ".index"),
                account.getFileName().toString().getBytes(StandardCharsets.UTF_8));
    }
    static String hash(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }
    LocalBookStore(Path file, char[] password) throws Exception {
        Files.createDirectories(file.getParent());
        lockChannel = FileChannel.open(Path.of(file + ".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        java.nio.channels.FileLock acquired = null;
        Connection opened = null;
        try {
            acquired = lockChannel.tryLock();
            if (acquired == null) throw new IllegalStateException("This saved account is already open in another app window.");
            Path saltFile = Path.of(file + ".salt"), dataFile = Path.of(file + ".sqlite");
            boolean exists = Files.exists(dataFile);
            byte[] salt;
            if (Files.isRegularFile(saltFile)) salt = Files.readAllBytes(saltFile);
            else {
                if (exists) throw new IllegalStateException("The saved database key is missing. Restore its backup.");
                salt = new byte[16]; new SecureRandom().nextBytes(salt); atomic(saltFile, salt);
            }
            if (salt.length != 16) throw new IllegalStateException("Invalid saved database key.");
            PBEKeySpec spec = new PBEKeySpec(password, salt, 600_000, 256);
            byte[] key;
            try { key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
            finally { spec.clearPassword(); }
            SQLiteConfig config;
            try { config = SQLiteMCSqlCipherConfig.getV4Defaults().withKey(HexFormat.of().formatHex(key)).build(); }
            finally { Arrays.fill(key, (byte)0); }
            if (exists) config.resetOpenMode(SQLiteOpenMode.CREATE);
            config.setBusyTimeout(5000); config.setJournalMode(SQLiteConfig.JournalMode.DELETE);
            config.setSynchronous(SQLiteConfig.SynchronousMode.FULL); config.setTempStore(SQLiteConfig.TempStore.MEMORY);
            config.enableLoadExtension(false);
            opened = config.createConnection("jdbc:sqlite:" + dataFile.toAbsolutePath().toUri().toASCIIString());
            try (Statement sql = opened.createStatement()) {
                if (!exists) sql.execute("CREATE TABLE workspace(id INTEGER PRIMARY KEY CHECK(id=1), state TEXT NOT NULL)");
                else try (ResultSet rows = sql.executeQuery("SELECT state FROM workspace WHERE id=1")) {
                    if (!rows.next()) throw new IllegalStateException("Saved workspace is incomplete. It has been preserved.");
                }
            }
            db = opened; lock = acquired;
        } catch (Exception failure) {
            if (opened != null) opened.close();
            if (acquired != null) acquired.release();
            lockChannel.close();
            throw new IllegalArgumentException("Cannot unlock the saved account. Use its last saved password; existing local changes have been preserved.", failure);
        }
    }
    ObjectNode read() throws Exception {
        try (Statement sql = db.createStatement(); ResultSet result = sql.executeQuery("SELECT state FROM workspace WHERE id=1")) {
            return result.next() ? (ObjectNode)JSON.readTree(result.getString(1)) : null;
        }
    }
    void write(ObjectNode state) throws Exception {
        db.setAutoCommit(false);
        try (PreparedStatement sql = db.prepareStatement("INSERT INTO workspace(id,state) VALUES(1,?) ON CONFLICT(id) DO UPDATE SET state=excluded.state")) {
            sql.setString(1, JSON.writeValueAsString(state)); sql.executeUpdate(); db.commit();
        } catch (Exception failure) { db.rollback(); throw failure; }
        finally { db.setAutoCommit(true); }
    }
    static void atomic(Path path, byte[] bytes) throws Exception {
        Path temp = Files.createTempFile(path.getParent(), ".saving-", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes); while (buffer.hasRemaining()) channel.write(buffer); channel.force(true);
            }
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
    }
    @Override public void close() throws Exception {
        try { db.close(); } finally { try { lock.release(); } finally { lockChannel.close(); } }
    }
}
