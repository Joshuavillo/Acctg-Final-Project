# BalanSync admin console

The desktop admin console includes overview totals, user search, suspension and
reactivation, session revocation, searchable activity logs, and service status.
The first administrator requested for this installation is **Josh**.

## Activate on the existing deployment

1. In TiDB SQL Editor, select the existing `balansync` database and run all of
   [`admin-setup-Josh.sql`](admin-setup-Josh.sql) as the schema/migration user.
   It creates two additive tables and grants the existing username `Josh` the
   `ADMIN` role. Existing passwords and books are preserved. The last query must
   return exactly one row with Josh's account, `ADMIN`, and `suspended = 0`.
   If it returns no rows, confirm the account's username before proceeding.
2. Keep Railway `BALANSYNC_SCHEMA_MODE=never`. Deploy the updated `BalanSyncApi`
   **after** this script succeeds. The runtime user needs CRUD access to both new
   tables, covered by the existing grant on `balansync.*`.
3. Open the updated desktop app and sign in online as Josh using the existing
   password. Select **Admin console** at the top of the sidebar.

For installations with a different first administrator, run
[`migrations/20261213-admin.sql`](migrations/20261213-admin.sql), then grant the
role to the verified existing user ID through the database administrator.
Public registration, profile preferences, and the desktop client cannot grant
administrator privileges. Roles are assigned to immutable user IDs, not names.

## Behavior and limits

- Every admin request checks live authorization. Changing a role takes effect
  for already-issued tokens. The desktop never saves admin privileges locally.
- Suspending a user revokes online sessions and blocks further online login and
  sync. Reactivating permits login again. Previously saved workspaces remain
  accessible on disconnected devices; suspension cannot remotely erase them.
- Revoke sessions ends existing tokens; it does not prevent a future valid login.
- Self-actions and changes to other administrators are blocked in the console.
  Admin accounts cannot delete themselves through My Account while privileged.
- Administrative access changes and their audit events commit together. Users'
  journal contents are not available in the console; only aggregate entry counts
  are shown. Passwords, tokens, reset codes and request bodies are never copied
  into activity logs. Administrator-supplied reasons are recorded; do not put
  secrets in those reasons.
- Activity history begins at deployment, with no reconstruction of earlier
  actions. Sync log rows describe requests, including retries; overview synced
  operation counts use committed deduplication receipts.
- Ordinary request events are recorded after requests complete. If audit storage
  is unavailable, the server logs a generic error; the event history can have
  gaps. Administrative changes fail and roll back if their audit insert fails.
- Lists use server-side filters and pages of 50. Refresh updates cloud totals;
  unsynced changes on other devices are not counted. There is no automatic
  deletion of audit events or sync receipts.

## Local verification

`mvn -f BalanSyncApi/pom.xml verify` tests role enforcement, protected accounts,
suspension, session revocation, audit metadata, and existing API behavior against
isolated in-memory databases. Desktop admin tests use a local mock API. These
checks do not deploy code, grant production roles, or mutate cloud accounts.
