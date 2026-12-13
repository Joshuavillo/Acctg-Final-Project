-- Select the existing BalanSync database in TiDB SQL Editor first.
-- This script adds admin support and grants ADMIN to the existing username Josh.
USE balansync;
CREATE TABLE IF NOT EXISTS api_user_access (
 user_id BIGINT NOT NULL PRIMARY KEY,
 role VARCHAR(16) NOT NULL DEFAULT 'USER', suspended BOOLEAN NOT NULL DEFAULT FALSE
) ENGINE=InnoDB CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS api_audit_events (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 occurred_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 actor_id BIGINT NULL, target_id BIGINT NULL,
 action VARCHAR(64) NOT NULL, outcome VARCHAR(16) NOT NULL, detail VARCHAR(400) NOT NULL,
 INDEX audit_time (occurred_at), INDEX audit_actor (actor_id)
) ENGINE=InnoDB CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

INSERT INTO api_user_access(user_id,role,suspended)
 SELECT id,'ADMIN',FALSE FROM users WHERE username='Josh'
 ON DUPLICATE KEY UPDATE role='ADMIN',suspended=FALSE;

-- Must return exactly one row with Josh's account, ADMIN, and suspended=0.
-- An empty result means the username differs; stop and check the actual username.
SELECT u.id,u.username,u.email,a.role,a.suspended
 FROM users u JOIN api_user_access a ON a.user_id=u.id WHERE u.username='Josh';
