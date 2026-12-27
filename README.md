# CyLibrarian Android

Current app version: **v0.0.3**.

Back up selected photo albums to Canalave over its private HTTPS portal.
The existing WireGuard connection can provide network access; the app does not
configure the VPN. Video is not included.

## Requirements

- Android 8.0 or later, with access to all photos.
- A CyLibrarian server with the mobile backup endpoints in
  `serenagrace/CyLibrarian` and its private portal enabled.
- The portal HTTPS address must match `canalave.portal_origin` and its
  certificate. An IP address requires a certificate valid for that IP.
  Android system and user-installed CA certificates are trusted.
- Any reverse proxy must permit request bodies up to 100 MiB and allow time for
  uploads. The server rejects larger files. Review proxy configuration before
  changing it; this project does not modify or restart deployed services.

The mobile endpoints use the existing portal session, origin, proxy, and network
checks. A portal configured for password-free login allows mobile uploads under
the same access policy. The Android app encrypts a saved portal password using
Android Keystore and excludes app data from device backup and transfer.

## Use

Install the release APK, allow access to all photos, and enter the portal address,
contributor, and portal password. Select the albums to include. The app starts
paused; clear **Pause automatic uploads** and save to start. For a portal with
password-free login, select that option instead of entering a password.

The progress display updates while the app is open. It shows the current scan,
upload progress, and counts sent for approval or waiting for the delay. Between
scans it shows the last scan result or error, the Android job's scheduling state,
and its estimated earliest start. Android may delay scheduled work. Upload
progress reports bytes sent by the app; the server must still accept the photo
into its approval queue.

The delay starts after the app discovers and reads a photo. Modified photos restart
the delay; deleted photos are not uploaded. Android schedules background scans,
so discovery and upload may occur later than the configured delay, especially
under Samsung battery restrictions. The app only scans photos available locally
through MediaStore. It checks content against Canalave before uploading and
rechecks accepted photos approximately daily. Matching archived or pending photos
gain the selected contributor without another upload or duplicate count. Failed
uploads are retried.

Uploads enter Canalave's existing inbox approval queue with the selected
contributor. They are not imported until approved. Files over 100 MiB and
unsupported image formats are skipped and counted in the app status. Removing
or changing the server address does not delete anything from Canalave.

## Build and CI

With JDK 21, Android SDK Platform 35, and Build Tools 35.0.0:

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
```

For a signed, non-debug release, keep the release keystore and its password in
the gitignored `.signing/` directory, then run `./gradlew assembleRelease`. The
APK is `app/build/outputs/apk/release/app-release.apk`. Preserve the signing key
securely: Android requires the same key for future upgrades. Never commit or
share the keystore or password. GitHub Actions runs the checks above and
publishes a debug APK as a CI artifact; release APKs are signed locally.
