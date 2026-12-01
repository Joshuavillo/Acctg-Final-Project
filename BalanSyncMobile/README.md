# BalanSync mobile

The mobile client uses the existing HTTPS API at `https://balansync-api.onrender.com`.
It shares accounts and saved books with the Windows app. It does not contain
MySQL credentials or connect directly to TiDB.

## Implemented

- Real registration and sign-in, plus a separate sample-data demo mode.
- Dashboard, searchable journal, entry details, and manual refresh.
- Create, edit, and confirm deletion of journal and adjusting entries.
- Chart of accounts and per-account ledger postings.
- All-date income statement, financial position, and trial balance.
- Phone layouts with the supplied BalanSync logo and bottom navigation.
- Asynchronous HTTPS networking, bounded responses, no redirect following,
  and no application-level automatic write retries.
- In-memory session tokens, sign-out revocation, and expired-session handling.
  Passwords and tokens are not written to disk.

If a write fails or its response is lost, the UI requires refreshing saved books
before another write. Refresh is also required to see changes made on another
device; this version does not provide automatic synchronization or simultaneous
edit conflict resolution.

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

As of December 1, 2026, the native build has **not been run successfully** and no
APK is available yet. WSL is not installed locally, and this PC's GitHub DNS
lookup failed during setup. Publishing/running the workflow and testing a phone
remain pending. iOS profiles remain preparatory and require macOS and signing.

## Verification

```powershell
mvn -f BalanSyncMobile/pom.xml verify
```

Tests cover API authentication and payloads, exact decimal currency, stale login
responses, session expiry, redirects, failed writes, demo isolation, registration,
journal mutations, recovery after uncertain saves, and phone/tablet layouts.
Local HTTP tests use loopback only; the public client rejects HTTP.

Screenshots are generated in `target/previews`. The JAR under `target` is a
desktop build artifact, not a phone installer. Current tests run against
local test doubles, not the production database.

## Remaining work and limits

- Run and fix the native Android build, then verify on a physical phone.
- Check keyboard behavior, safe areas, native back navigation, rotation, and
  app suspension/resume on that device.
- Configure stable release signing before wider distribution.
- Account creation/editing, profile settings, password changes, report export,
  and date-filtered reports remain available through the Windows app rather than
  these initial mobile screens. Online password recovery still needs server
  email delivery setup.
- Offline writes and persistent sign-in are not implemented. Persistent sign-in
  would require Android Keystore/iOS Keychain integration.

The mobile client is separate from the working Windows release and backend.
