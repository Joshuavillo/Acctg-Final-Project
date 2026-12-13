-- Run against the existing BalanSync database before deploying the admin API.
CREATE TABLE IF NOT EXISTS api_user_access (
 user_id BIGINT NOT NULL PRIMARY KEY,
 role VARCHAR(16) NOT NULL DEFAULT 'USER',
 suspended BOOLEAN NOT NULL DEFAULT FALSE
) ENGINE=InnoDB CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS api_audit_events (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 occurred_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 actor_id BIGINT NULL, target_id BIGINT NULL,
 action VARCHAR(64) NOT NULL, outcome VARCHAR(16) NOT NULL,
 detail VARCHAR(400) NOT NULL,
 INDEX audit_time (occurred_at), INDEX audit_actor (actor_id)
) ENGINE=InnoDB CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
-- Grant the first administrator separately using the instructions in ADMIN-SETUP.md.
-- No existing account is automatically promoted.
