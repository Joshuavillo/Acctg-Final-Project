-- Additive bootstrap for an empty database OR the existing BalanSync schema.
-- Run with a migration user, then use a runtime user with only CRUD permissions.
-- Owner/account constraints are installed on NEW tables only. This is not an
-- ALTER migration for existing databases. Do not import orphaned legacy records.
CREATE TABLE IF NOT EXISTS api_user_access (
 user_id BIGINT NOT NULL PRIMARY KEY, role VARCHAR(16) NOT NULL DEFAULT 'USER',
 suspended BOOLEAN NOT NULL DEFAULT FALSE
) ENGINE=InnoDB CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS api_audit_events (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 occurred_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 actor_id BIGINT NULL, target_id BIGINT NULL,
 action VARCHAR(64) NOT NULL, outcome VARCHAR(16) NOT NULL, detail VARCHAR(400) NOT NULL,
 INDEX audit_time (occurred_at), INDEX audit_actor (actor_id)
) ENGINE=InnoDB CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS api_sync_receipts (
 user_id BIGINT NOT NULL, operation_id CHAR(36) NOT NULL,
 request_hash CHAR(64) NOT NULL, response_json MEDIUMTEXT NOT NULL,
 PRIMARY KEY (user_id, operation_id)
) ENGINE=InnoDB CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS users (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 full_name VARCHAR(255) NOT NULL, username VARCHAR(191) NOT NULL UNIQUE,
 email VARCHAR(191) NOT NULL UNIQUE, phone VARCHAR(32) NOT NULL,
 password_hash VARCHAR(128) NOT NULL, password_salt VARCHAR(64) NOT NULL,
 created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS accounting_accounts (
 user_id BIGINT NOT NULL, number VARCHAR(30) NOT NULL, name VARCHAR(191) NOT NULL,
 type VARCHAR(20) NOT NULL, category VARCHAR(100) NOT NULL, normal_balance VARCHAR(6) NOT NULL,
 PRIMARY KEY (user_id, number), UNIQUE KEY account_name (user_id, name),
 CONSTRAINT accounts_owner FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS accounting_entries (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY, user_id BIGINT NOT NULL,
 entry_date DATE NOT NULL, description VARCHAR(500) NOT NULL,
 debit_account VARCHAR(191) NOT NULL, credit_account VARCHAR(191) NOT NULL,
 amount DECIMAL(18,2) NOT NULL, adjustment BOOLEAN NOT NULL DEFAULT FALSE,
 INDEX entries_by_user (user_id, entry_date),
 CONSTRAINT entries_owner FOREIGN KEY (user_id) REFERENCES users(id),
 CONSTRAINT entries_debit FOREIGN KEY (user_id, debit_account) REFERENCES accounting_accounts(user_id, name),
 CONSTRAINT entries_credit FOREIGN KEY (user_id, credit_account) REFERENCES accounting_accounts(user_id, name)
) ENGINE=InnoDB CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS user_settings (
 user_id BIGINT NOT NULL, setting_key VARCHAR(64) NOT NULL, setting_value TEXT NOT NULL,
 PRIMARY KEY (user_id, setting_key),
 CONSTRAINT settings_owner FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS api_sessions (
 token_hash CHAR(64) NOT NULL PRIMARY KEY, user_id BIGINT NOT NULL,
 expires_at TIMESTAMP NOT NULL, INDEX sessions_by_user (user_id), INDEX sessions_expiry (expires_at),
 CONSTRAINT sessions_owner FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS api_password_resets (
 challenge_hash CHAR(64) NOT NULL PRIMARY KEY, user_id BIGINT NOT NULL,
 code_hash CHAR(64) NOT NULL, expires_at TIMESTAMP NOT NULL, attempts_left INT NOT NULL,
 reset_token_hash CHAR(64), INDEX resets_by_user (user_id), INDEX resets_expiry (expires_at),
 CONSTRAINT resets_owner FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB;
