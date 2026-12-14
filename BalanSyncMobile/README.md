# BalanSync mobile

The mobile client uses the existing HTTPS API at `https://balansync-api-production.up.railway.app`.
It shares accounts and saved books with the Windows app. It does not contain
MySQL credentials or connect directly to TiDB.

## Implemented

- Real registration and sign-in, plus a separate sample-data demo mode.
- Forgot-password flow: request an email code, verify it, and set a new password
  through the existing server API, including expired-code and retry handling.
- Dashboard, searchable journal, entry details, and manual Sync with a status badge.
- Create, edit, and confirm deletion of journal and adjusting entries.
- Chart of accounts and per-account ledger postings.
- All-date income statement, financial position, and trial balance.
- Phone layouts with the supplied BalanSync logo and bottom navigation.
- Asynchronous HTTPS networking, bounded responses, no redirect following,
  and no application-level automatic write retries.
- In-memory session tokens, sign-out revocation, and expired-session handling.
  Passwords and tokens are not written to disk.
- Encrypted SQLite books and a durable sync queue. Journal changes save locally,
  even while online, and upload only when Sync is pressed.
- Offline sign-in after one successful online login on this device. Both the
  saved email and username work. Explicit server rejection never falls back offline.
- Admin overview, searchable/paged users and activity logs, suspension/reactivation,
  session revocation with reasons, and live system status. Access is granted by
  the server's role, never by a hardcoded username; Josh's existing ADMIN role works.
- Admin navigation and old data remain visible while only data areas refresh.
  Stale responses cannot replace another section. Failed refreshes disable user
  actions until fresh data is loaded. There is no Return to workspace button.
- Shared green leaf branding on Login and Create Account, stacked on phones and
  side-by-side on wider screens, with the desktop green/mint color scheme.

Sync uses the same revision and receipt API as Windows. An interrupted upload
retries the exact saved operation ID and revision, preventing duplicate entries.
Cloud conflicts pause uploads and preserve local changes. Review compares the
local and cloud entries; explicit confirmation reapplies pending edits over the
reviewed cloud version, keeping unrelated cloud records. Press Sync afterwards.
If a pending edit targets a deleted cloud entry, resolution stops without
discarding local data. Admin actions always require a live online session.

## Local storage and offline use

Sign in online once. Save an entry, turn off Wi-Fi, sign out, and sign back in
with the same password. The saved books and pending changes reopen locally.
To upload after an offline login, reconnect, sign in online, then press Sync.
Signing out keeps the encrypted database but forgets the session token and
closes the database. No automatic sign-in or background upload is performed.

SQLite uses SQLCipher 4 configuration through SQLite Multiple Ciphers JDBC
3.53.4.0, with a per-account salt and PBKDF2-HMAC-SHA256 (600,000 iterations).
The snapshot and pending operations are committed together. On Android, data is
in private app storage under `offline`; the desktop preview uses
`%USERPROFILE%\.balansync\mobile-offline`. Each API origin has a separate folder.
Keep the `.sqlite`, `.salt`, and `.index` files together when making a backup.
Ordinary SQLite viewers cannot read the encrypted data without its key.

The local copy uses the last password saved on this device. If the cloud password
is reset elsewhere, an existing local database is preserved and cannot be opened
with the new password. Local password migration/recovery needs implementation;
do not delete the local database if it contains pending changes. Clearing Android
app data or uninstalling removes unsynced books.

## Run on this PC

Use JDK 21 and Maven:

```powershell
.\BalanSyncMobile\run-preview.ps1
```

The default connects to the real API. To use sample data only:

```powershell
.\BalanSyncMobile\run-preview.ps1 -Demo
```

The demo cannot access real accounts or save changes. The preview window is not
an Android emulator and does not prove native phone compatibility.

## Android build

See [Android build and phone testing](ANDROID-TESTING.md). The prepared workflow
is `.github/workflows/mobile-android.yml`. It builds a test APK on Linux using
Gluon, so WSL is not needed on the development PC.

The previous Android build succeeded on December 3, 2026, on branch `codex/mobile-android`
at commit `72698c4`, including password recovery. Download it from [build 4](https://github.com/Joshuavillo/Acctg-Final-Project/actions/runs/47071420686).
The verified local copy is `dist/android-test-4/BalanSync-Android-test.apk`.
It is an ARM64 test APK, signed with a debug key, with Android API 21 minimum and
API 36 target. Signature, checksum, manifest, and ZIP alignment were checked on
December 3. Installation and a cold launch of build 3 succeeded on a TECNO Camon 40 Pro 5G
that day; its branded sign-in screen rendered and the process remained running.
Build 4 was also installed and launched successfully after the owner authorized
replacement. Sign-in, password recovery with a real email, shared records, and
the remaining device checks are pending. iOS remains unbuilt.

APK SHA-256: `4ee2b5a251b8fae41c58d7bd8809bec8044755b8c2c268e5a78d59790c918788`.

## Verification

```powershell
mvn -f BalanSyncMobile/pom.xml verify
```

The December 14 update requires a new APK; build 4 does not contain these changes.
The Android workflow packages the ARM64 encrypted SQLite native library and
uses Gluon Attach for private storage. Desktop preview tests do not validate
the native library on an Android device.

Tests cover API authentication and payloads, exact decimal currency, stale login
responses, session expiry, redirects, failed writes, demo isolation, registration,
journal mutations, encrypted storage, offline aliases, wrong-password rejection,
manual-only uploads, ID remapping, lost sync acknowledgements, conflict review,
admin access revocation, localized loading, and phone/tablet layouts.
Local HTTP tests use loopback only; the public client rejects HTTP.

Screenshots are generated in `target/previews`. The JAR under `target` is a
desktop build artifact, not a phone installer. Current tests run against
local test doubles, not the production database.

## Remaining work and limits

- Verify sign-in and shared records on the connected physical phone.
- Check keyboard behavior, safe areas, native back navigation, rotation, and
  app suspension/resume on that device.
- Configure stable release signing before wider distribution.
- Account creation/editing, profile settings, password changes, report export,
  and date-filtered reports remain available through the Windows app rather than
  these initial mobile screens. Password recovery uses the server's configured
  email provider; email credentials remain on the server.
- Persistent sign-in is not implemented. Users unlock local storage with their
  password each session. iOS encrypted SQLite packaging remains unverified.

The mobile client is separate from the working Windows release and backend.
