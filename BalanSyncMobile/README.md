# BalanSync mobile

The mobile client uses the existing HTTPS API at `https://balansync-api.onrender.com`.
It shares accounts and saved books with the Windows app. It does not contain
MySQL credentials or connect directly to TiDB.

## Implemented

- Real registration and sign-in, plus a separate sample-data demo mode.
- Forgot-password flow: request an email code, verify it, and set a new password
  through the existing server API, including expired-code and retry handling.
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

The Android build succeeded on December 2, 2026, on branch `codex/mobile-android`
at commit `1dce192`. Download it from [build 3](https://github.com/Joshuavillo/Acctg-Final-Project/actions/runs/46817515442).
The verified local copy is `dist/android-test-3/BalanSync-Android-test.apk`.
It is an ARM64 test APK, signed with a debug key, with Android API 21 minimum and
API 36 target. Signature, checksum, manifest, and ZIP alignment were checked on
December 3. Installation and a cold launch succeeded on a TECNO Camon 40 Pro 5G
that day; its branded sign-in screen rendered and the process remained running.
Sign-in, shared records, and the remaining device checks are pending. iOS remains
unbuilt.

APK SHA-256: `1cc0870f05b839857530f619563fd75bf6c5d9865ecd8785983d280520612f8c`.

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

- Verify sign-in and shared records on the connected physical phone.
- Check keyboard behavior, safe areas, native back navigation, rotation, and
  app suspension/resume on that device.
- Configure stable release signing before wider distribution.
- Account creation/editing, profile settings, password changes, report export,
  and date-filtered reports remain available through the Windows app rather than
  these initial mobile screens. Password recovery uses the server's configured
  email provider; email credentials remain on the server.
- Offline writes and persistent sign-in are not implemented. Persistent sign-in
  would require Android Keystore/iOS Keychain integration.

The mobile client is separate from the working Windows release and backend.
