# BalanSync Android testing

This is an Android test build, not a Play Store release. It connects to the same
online API as the Windows app. An online login first saves an encrypted local
workspace. Book edits stay local until Sync is pressed; Sync affects the account's
actual online records. Use a disposable test account first.

## Current status

The December 14 source update adds encrypted SQLite offline books, manual Sync,
offline sign-in, the protected admin console, localized admin loading, shared
Login/Create Account leaf branding, and refreshed mobile navigation, account,
settings, and admin-console screens. Refresh is aligned beside each Admin section's
title and description. Android test build 13 includes these changes and passed
native compilation and packaging. The new SQLite library was verified inside the
APK. Current device checks below remain pending.

Additional device checks for this update:

- Online login, save an entry, verify the cloud is unchanged until Sync.
- Airplane mode, sign out, relaunch, sign in using both saved email and username.
- Wrong offline password must fail; online authentication rejection must not unlock
  the offline copy. A different account must not see these saved books.
- Reconnect, sign in online, Sync, and verify exactly one cloud entry.
- Queue a new entry, edit it, delete it, then Sync; verify remapped IDs and final state.
- Interrupt Sync and retry; verify no duplicates and no lost local edits.
- Change cloud books from Windows, then Sync on mobile; review the conflict before
  applying local edits. A deleted cloud entry must pause rather than discard data.
- Josh's online ADMIN session must show overview/users/logs/status. Ordinary users
  and offline sessions must not have admin access. Check suspension and revocation
  only on a disposable account and verify the audit reason.
- Refresh each admin section: navigation stays usable and existing rows remain.
- Confirm admin tabs stay on one row, and bottom navigation stays green with the
  active tab highlighted white. Check Account and Settings on narrow phone widths.
- Confirm Login/Create Account branding on phone, landscape, tablet, and with keyboard.
- Verify the packaged encrypted SQLite library loads after a cold launch. This
  cannot be proven by Windows JVM tests.

Do not uninstall an older build with pending local changes. Export/back up or sync
them first. A different debug signing certificate may prevent an in-place update.

Native Android compilation and packaging succeeded in
[build 13](https://github.com/Joshuavillo/Acctg-Final-Project/actions/runs/49299472522)
on December 14, 2026, at commit `4ca1f23`. All 25 tests passed in CI; the mobile
UI suite also passed locally. The APK passed signature, checksum, ZIP alignment,
and encrypted SQLite
ARM64 library verification. It targets ARM64, minimum API 21, target API 36,
and retains the BalanSync branding and HTTPS configuration.

Local installer: `dist/android-test-13/BalanSync Mobile Preview.apk` (about 34.1 MiB).
SHA-256: `ea8656b20a7fca9e21b4c9c9511b2e51f15110b06844f788d420207b4acca9a4`.

On December 3, 2026, build 3 installed successfully over USB on a TECNO Camon 40
Pro 5G (TECNO_CM7). A cold launch completed successfully, the process remained
running, and a device screenshot confirmed the branded sign-in screen. The
inspected startup logs showed no application crash. This is an installation and
launch smoke test only: sign-in, shared records, keyboard, lifecycle, and the
remaining checks below still need device testing.
Build 4 has a different debug signing certificate and requires uninstalling
build 3 before installation. This clears local app state and unsaved input;
saved online records remain. Get the phone owner's permission before uninstalling.
With the owner's authorization, build 4 was installed on the same TECNO on
December 3. Its cold launch succeeded and the inspected app startup logs showed
no crash. Recovery-screen interaction and real email delivery remain unverified.
Build 13 has not been installed on a device yet; repeat device checks before
relying on the new offline SQLite features.
A desktop JAR is not an APK and cannot be installed on a phone.

## Build on GitHub

The workflow is `.github/workflows/mobile-android.yml`. It builds on Ubuntu,
uses Gluon's Android toolchain, applies the BalanSync logo, and uploads a test APK.
It does not publish to Google Play or require database credentials.

1. Push the reviewed mobile module and workflow to the `codex/mobile-android`
   branch of the repository. The workflow runs automatically for that branch.
   Alternatively, after the workflow is on the default branch, open **Actions →
   BalanSync Android test APK → Run workflow**.
2. Wait for the build to finish successfully. Native build failures must be fixed
   before there is an APK to distribute.
3. Download the `BalanSync-Android-test-<run number>` artifact from the run page.
4. Extract the ZIP. It contains the APK, checksum, and these instructions.

The workflow uses a standard Linux runner. Confirm GitHub's current free allowance
before running it in a private repository. It is currently intended for this
project's public repository. No paid runner or store publishing is configured.

Gluon signs this first APK with a debug key. It is for device testing. A stable
release signing key is needed before ongoing distribution; different debug keys
can require uninstalling an older test build before installing another.

## Install and test

Use a compatible 64-bit ARM Android phone. Copy the APK to it and open the file;
Android may ask you to allow installation from the file manager. Or, with USB
debugging enabled, run `adb install -r path/to/BalanSync.apk` using the actual APK
filename. Do not share your database password or server environment file.

Test the following on the actual phone:

- Install, launch, and check the BalanSync icon, status bar, and screen edges.
- Register a disposable account; sign in and sign out.
- From sign-in, choose Forgot password, request a code for an account you own,
  and check your email. Verify the code, set a new password, and sign in with it
  on both Android and Windows. Also check incorrect and expired codes. Never
  include real codes or passwords in screenshots or logs sent to others.
- Check the software keyboard, scrolling, dropdowns, date picker, and Android
  back gesture/button. Native back and lifecycle behavior are not yet verified.
- Create, edit, and delete a journal entry; verify ledger and report totals.
- Sign in to the same test account on Windows and confirm the saved records.
  Use Refresh on mobile to fetch Windows changes.
- Sign in as a different account and confirm the first account's data is absent.
- Turn off internet during a save. The app should require refresh before another
  write; inspect saved records before repeating the transaction.
- Background, resume, rotate, and force-close/reopen the app. Sessions are held
  only in memory, so reopening after process termination requires sign-in.
- Test after the free API host has been idle. Its first response can take about
  a minute; the client waits up to two minutes for a response.

Do not label the APK as device-tested until these checks have been performed.

## Local Linux / WSL build

Follow the [Gluon prerequisites](https://docs.gluonhq.com/#_android), including a
compatible Gluon GraalVM, Maven, Linux build libraries, and Android SDK/NDK.
The plugin can download its required Android tools. Then, from the repository:

```sh
mvn -B -ntp -f BalanSyncMobile/pom.xml -Pandroid gluonfx:build gluonfx:package
python3 BalanSyncMobile/tools/prepare-android.py
mvn -B -ntp -f BalanSyncMobile/pom.xml -Pandroid gluonfx:package
```

The first packaging pass generates Gluon's activity/manifest structure. The
helper preserves that structure, adds the supplied logo, disables cleartext
connections and backups, ensures internet permission, and stages the encrypted
SQLite ARM64 library in Gluon's Android source overrides, and configures the
generated Gradle project to include it as a native library. The second pass uses
these overrides. Generated overrides live under `BalanSyncMobile/src/android/`
and are ignored by Git; never put signing secrets there. The helper refuses to
replace an existing manifest that it did not generate.

Look for the APK under `BalanSyncMobile/target/gluonfx/aarch64-android/gvm/`.
