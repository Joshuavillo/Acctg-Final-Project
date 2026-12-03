# BalanSync Android testing

This is an Android test build, not a Play Store release. It connects to the same
online API as the Windows app. Internet access is required. Use a disposable test
account first: edits and deletions affect that account's actual online records.

## Current status

Native Android compilation and packaging succeeded in
[build 3](https://github.com/Joshuavillo/Acctg-Final-Project/actions/runs/46817515442)
on December 2, 2026. All 11 tests passed on Windows and Linux. On December 3,
the downloaded APK passed signature, checksum, and ZIP alignment verification;
its manifest confirms the BalanSync icon, internet permission, disabled backups,
and disabled cleartext traffic. It targets ARM64, minimum API 21, target API 36.

Local installer: `dist/android-test-3/BalanSync-Android-test.apk` (about 32.3 MiB).
The GitHub artifact retains the original filename `BalanSync Mobile Preview.apk`;
renaming it locally did not change its contents or signature.
SHA-256: `1cc0870f05b839857530f619563fd75bf6c5d9865ecd8785983d280520612f8c`.

On December 3, 2026, the APK installed successfully over USB on a TECNO Camon 40
Pro 5G (TECNO_CM7). A cold launch completed successfully, the process remained
running, and a device screenshot confirmed the branded sign-in screen. The
inspected startup logs showed no application crash. This is an installation and
launch smoke test only: sign-in, shared records, keyboard, lifecycle, and the
remaining checks below still need device testing.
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
connections and backups, and ensures internet permission. The second pass uses
these overrides. Generated overrides live under `BalanSyncMobile/src/android/`
and are ignored by Git; never put signing secrets there. The helper refuses to
replace an existing manifest that it did not generate.

Look for the APK under `BalanSyncMobile/target/gluonfx/aarch64-android/gvm/`.
