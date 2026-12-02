# BalanSync shared database and API

The Windows release communicates with this API over HTTPS. Only the server
has database credentials. Each app user signs in with their own BalanSync account;
they do not receive a MySQL login. The server obtains the owner ID from the
authenticated session, and scopes accounts, journal entries and settings to it.

The packaged desktop app uses this API. The development app can still use local
MySQL when no `balansync.api.url` system property or `BALANSYNC_API_URL` environment
variable is set. See [Windows build instructions](../BalanSync/WINDOWS-BUILD.md).

The API is deployed at `https://balansync-api.onrender.com`. On November 27,
2026 (Asia/Singapore), live checks against TiDB verified registration, sign-in,
starter accounts, journal persistence, separate users' entries and settings,
blocked cross-user edits/deletions, and session revocation on logout. Saved data
survived signing out and back in. Both disposable accounts and their records
were deleted after verification. Persistence across a service restart was not
tested in this run.

## Free class-project setup

Use **TiDB Cloud Starter (MySQL-compatible)** for storage and **Render Free** for
the Java API. Start with an empty cloud database; leave the existing local
`balansync` database intact.

As checked on November 26, 2026:

- TiDB's eligible Starter instances include 5 GiB row storage, 5 GiB columnar
  storage and 50 million request units per instance per month. Keep the free
  allowance and do not enable paid scaling. Quota exhaustion can limit access.
  See [TiDB plans](https://docs.pingcap.com/tidbcloud/select-cluster-tier/).
- Render Free sleeps after 15 idle minutes and can take around a minute to wake.
  It has monthly usage limits and may suspend services with excessive outbound
  traffic, including database traffic. Use the Free service plan and avoid paid
  resources or paid overages. See [Render Free](https://render.com/docs/free).
- Render Free blocks SMTP ports 25, 465 and 587. Password recovery supports
  Resend over HTTPS; configure it as described below. Registration and password
  sign-in do not require email delivery.

## 1. Create the empty database

1. Sign up at [TiDB Cloud](https://tidbcloud.com/) and create a **Starter** instance
   with **MySQL compatibility**. Keep its free quota. Use the closest available
   region to the API host where practical.
2. Generate the complete schema file from the repository root:

   ```powershell
   .\BalanSyncApi\prepare-database.ps1
   ```

3. In the new instance's SQL Editor, run
   `BalanSyncApi/target/database/setup.sql`. It creates `balansync` and six empty
   tables. Stop on any error. If `balansync` already exists, inspect it first;
   use `-DatabaseName balansync_demo` to prepare a different, new database.
4. Verify the selected database:

   ```sql
   USE balansync;
   SHOW TABLES;
   SELECT COUNT(*) AS registered_users FROM users;
   SELECT TABLE_NAME, CONSTRAINT_NAME
   FROM information_schema.TABLE_CONSTRAINTS
   WHERE CONSTRAINT_SCHEMA = DATABASE() AND CONSTRAINT_TYPE = 'FOREIGN KEY';
   ```

Expect six tables, zero registered users and seven foreign keys. User records,
password hashes, accounts, entries, settings, sessions and reset challenges are
stored server-side. Passwords are salted PBKDF2 hashes; session tokens are stored
as hashes. The new foreign keys reject orphaned users and references to another
user's accounts. They are not a substitute for API authentication.

The schema is compatible with the existing core table layout, but
`CREATE TABLE IF NOT EXISTS` does not retrofit constraints into old tables.
Do not run this as a cleanup or migration against the existing local database.

## 2. Create the API's database login

Use the instance's administrator connection for setup only. Find the username
prefix in TiDB's **Connect** dialog. Replace both placeholders below locally,
using a new random password (a password-manager-generated alphanumeric password
avoids SQL quoting issues). Keep the password out of source control and chat:

```sql
CREATE USER 'YOUR_PREFIX.balansync_api'@'%' IDENTIFIED BY 'REPLACE_WITH_NEW_RANDOM_PASSWORD';
GRANT SELECT, INSERT, UPDATE, DELETE ON balansync.* TO 'YOUR_PREFIX.balansync_api'@'%';
SHOW GRANTS FOR 'YOUR_PREFIX.balansync_api'@'%';
```

Use your chosen database name if it differs. TiDB Starter's username prefix is
required for both account creation and connections. See
[TiDB connection instructions](https://docs.pingcap.com/tidbcloud/connect-via-standard-connection-serverless/)
and [username prefixes](https://docs.pingcap.com/tidbcloud/select-cluster-tier/?compatibility=mysql&plan=starter).

## 3. Deploy the API

The root `render.yaml` defines one Free Docker web service. It builds only
`BalanSyncApi`; the desktop launcher and local credentials are not in the Docker
build context. The Docker build runs the API tests before packaging.

Once the reviewed source is available in your Git repository, connect that repo
to Render and create a Blueprint using `render.yaml`. Alternatively, create a
Free web service with root directory `BalanSyncApi`, Docker runtime, Dockerfile
`./Dockerfile`, and health path `/health`. Configure these server secrets:

| Variable | Value |
| --- | --- |
| `BALANSYNC_DB_URL` | `jdbc:mysql://YOUR_HOST:4000/balansync?sslMode=VERIFY_IDENTITY&connectionTimeZone=UTC` |
| `BALANSYNC_DB_USER` | `YOUR_PREFIX.balansync_api` |
| `BALANSYNC_DB_PASSWORD` | The API database user's password |
| `BALANSYNC_SCHEMA_MODE` | `never` |

Use the host and port supplied by TiDB. Keep TLS hostname/certificate validation
enabled. The application listens on the hosting platform's `PORT` (default 8080).
`.env.example` is documentation only; Java does not load it automatically.

Keep the final HTTPS service URL for the Windows app configuration. `/health`
confirms that the API process runs; it does not prove database connectivity.
Before release, register two disposable app accounts through the hosted API,
sign in, save a journal entry for one, and confirm the other cannot read, edit,
or delete it. Test sign-out and sign-in again after a service restart.

## 4. Enable password recovery with Resend

The API can send verification codes through [Resend's HTTPS API](https://resend.com/docs/api-reference/emails/send-email),
which avoids Render Free's SMTP port restrictions. Desktop and mobile clients
continue using the existing recovery endpoints; no client rebuild is needed.

1. In [Resend Domains](https://resend.com/domains), add a domain you own and
   complete its DNS verification. Use a sender address on that verified domain.
2. In [Resend API Keys](https://resend.com/api-keys), create a key with sending
   permission for that domain.
3. Open **Render Dashboard → balansync-api → Environment** and add:

   | Key | Value |
   | --- | --- |
   | `BALANSYNC_MAIL_PROVIDER` | `resend` |
   | `RESEND_API_KEY` | Your actual Resend API key (starts with `re_`) |
   | `BALANSYNC_MAIL_FROM` | `BalanSync <noreply@your-verified-domain.com>` using your real domain |

4. Save the environment settings and deploy the source containing
   `RecoveryEmailSender.java`. Environment variables alone do not upgrade an old
   deployment. `render.yaml` declares these settings for new Blueprint services;
   add them manually for an existing service if they are absent.
5. In BalanSync, request recovery for an account whose mailbox you control.
   Check the inbox/spam folder and the Resend email delivery dashboard, enter
   the six-digit code within ten minutes, and complete the password change.

For a limited test before domain verification, use
`BalanSync <onboarding@resend.dev>` as `BALANSYNC_MAIL_FROM` and recover a BalanSync
account registered with the same email address as your Resend account.
[Resend's test domain can only send to your own account email](https://resend.com/docs/knowledge-base/403-error-resend-dev-domain).
Sending to other app users requires your verified domain; a Gmail address is
not a verified sender domain you own.

Keep the API key only in the API server environment. Do not put it in the
Windows launcher, mobile app, repository, or chat. `.env.example` is a reference;
Java does not load it automatically.

If recovery reports **not configured**, check all three variables and redeploy.
If it reports **unable to send**, check the API key's sending permission, sender
domain verification, test-domain recipient restrictions, and Resend quota.
Render logs record the provider HTTP status for rejected requests without
logging API keys, codes, addresses, or provider response bodies. A provider
acceptance does not guarantee inbox delivery; inspect Resend's delivery status.

On a host that permits SMTP, `BALANSYNC_MAIL_PROVIDER=smtp` retains the previous
STARTTLS transport with `BALANSYNC_SMTP_HOST`, `BALANSYNC_SMTP_PORT` (587),
`BALANSYNC_SMTP_USER`, and `BALANSYNC_SMTP_PASSWORD`. Set `BALANSYNC_MAIL_FROM`, or
leave it unset to use the legacy `BALANSYNC_SMTP_FROM`. SMTP remains the default
when no provider is specified; use `resend` explicitly on Render Free.

## Verification and remaining work

Login loads starter accounts once, adds any missing defaults with one multi-row
insert, and skips account writes entirely when the defaults already exist.
Customized account numbers/names and classifications are preserved. The API
still returns the full workspace in the login response, so the desktop client
does not need a second `/me` request. `UserIsolationTest` checks these behaviors
and the number of starter-account insert statements.

The desktop app sends one background `/health` request at startup to overlap
server wake-up and connection setup with entering credentials. It does not wait
for that request or periodically ping the server. Cloud requests no longer open
a separate connection dialog; the current window remains visible and input is
temporarily blocked during sequential saves. Login retains its button spinner.
Deploy the updated API and rebuild the desktop app to use both changes.
Render Free can still delay the first request after idle; these changes do not
remove hosting cold starts, and production login latency must be measured after
deployment.

```powershell
mvn -B -ntp -f BalanSyncApi/pom.xml test
```

`UserIsolationTest` uses H2 in MySQL compatibility mode and loads the same schema.
It exercises actual controllers, authentication filters and SQL, including
unauthenticated access, forged owner IDs, account/settings/entry isolation,
batch rollback, password/session revocation, deletion and foreign-key checks.
It does not connect to local or cloud MySQL and is not a TiDB compatibility test.

The local desktop persistence suite was also run successfully against MySQL.
Cloud provisioning, live TiDB verification, and the desktop HTTPS client are
complete. The Windows packaging script bundles the runtime and branded icon.
Email recovery supports Resend over HTTPS once the server settings above are
configured and the updated API is deployed. `RecoveryEmailSenderTest` checks
the Resend request, sanitized provider failures/timeouts, missing configuration,
and SMTP compatibility with mocked transports. `PasswordRecoveryTest` checks
code verification, password replacement, session revocation, unknown accounts,
and transaction rollback when delivery fails using H2. These automated tests
do not send real mail; live delivery still needs verification after deployment.
The local launcher must not be shipped with database or email-provider secrets.

Database constraint references:
[MySQL foreign keys](https://dev.mysql.com/doc/refman/8.0/en/create-table-foreign-keys.html),
[TiDB foreign keys](https://docs.pingcap.com/tidbcloud/foreign-key/).
