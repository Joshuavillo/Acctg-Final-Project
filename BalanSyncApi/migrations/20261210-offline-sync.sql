-- Additive migration for the existing TiDB/MySQL database. No existing book data is changed.
-- Run once with your schema/migration account before deploying the offline-sync API.
CREATE TABLE IF NOT EXISTS api_sync_receipts (
 user_id BIGINT NOT NULL, operation_id CHAR(36) NOT NULL,
 request_hash CHAR(64) NOT NULL, response_json MEDIUMTEXT NOT NULL,
 PRIMARY KEY (user_id, operation_id)
) ENGINE=InnoDB CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
-- Do not purge receipts while a device may replay an offline operation.
