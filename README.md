# CyLibrarian Android

Current app version: **v1.2.0**.

Browse media and texts and back up selected photo and video albums to Canalave over its
private HTTPS portal.
The existing WireGuard connection can provide network access; the app does not
configure the VPN. Settings links to the official WireGuard app on Google Play;
configure a tunnel separately.

## Requirements

- Android 8.0 or later, with access to photos and videos.
- CyLibrarian 2.3 or later for browsing and review, and 2.3.1 or later for photo
  backup. Photo backup uses the mobile backup endpoints in
  `serenagrace/CyLibrarian` and its private portal enabled.
- Video backup requires CyLibrarian 2.3.4 or later.
  Video playback depends on Android's supported codecs.
- The portal HTTPS address must match `canalave.portal_origin` and its
  certificate. An IP address requires a certificate valid for that IP.
  Android system and user-installed CA certificates are trusted.
- Any reverse proxy must permit request bodies up to 2 GiB and allow time for
  uploads. The server rejects larger files. Review proxy configuration before
  changing it; this project does not modify or restart deployed services.

The mobile endpoints use the existing portal session, origin, proxy, and network
checks. A portal configured for password-free login allows mobile uploads under
the same access policy. The Android app encrypts a saved portal password using
Android Keystore and excludes app data from device backup and transfer.

## Use

Install the release APK, allow access to photos and videos, and enter the portal address,
contributor, and portal password. Select the albums to include. The app starts
paused; clear **Pause automatic uploads** and save to start. For a portal with
password-free login, select that option instead of entering a password.

The navigation drawer opens Media, Text, Ingest, Review, and Settings. Browse
supports search, filters, and a draggable date rail.
Tap Search and press the keyboard's search key to submit. The search bar hides
when scrolling down and reappears when scrolling up; its X clears the search.
Photo browsing defaults to the contributor in Settings; the contributor filter
can select other contributors or all contributors.
The current date and timeline handle appear while scrolling; drag the handle to
show the other dates and jump through the gallery. Swiping photos normally does
not activate the timeline. With the corresponding server update, items without
capture dates appear last under No Date. Date-range filters use capture dates.

Long-press a photo or text to select it; tap more items to toggle them. In
selection mode, long-press and drag to apply the majority selection state to a
range (ties select it); hold near an edge to scroll. The toolbar adds tags or a
collection, archives, or moves the selection to Trash.
Bulk actions keep loaded previews and anchor the grid to an unaffected visible
item, or the nearest preceding survivor. Non-disruptive tags do not reload search
results; adding an excluded tag removes only affected items with CyLibrarian 2.4.
Pull down at the top of Browse to refresh, including after a connection failure.

The image viewer provides
Favorites, Archive, metadata, collections, Trash, download, and clipboard actions.
Swipe between neighboring browse items; double-tap or pinch to zoom. Photo
and video swipes track the finger and can be reversed before release. The drawer
also tracks reversible swipes; screen transitions and loading indicators provide
feedback while navigating and waiting for media. Preview
images are cached in memory and in app-private storage (up to 512 MiB, with
unused entries expiring after 30 days). Android can clear this cache when needed.
Faces groups similar detected faces, including unnamed people. Open a group to
review its photos, name it, or merge it into another person.
The app's native layouts are independent of the web portal. Settings controls
appearance, certificate settings, and update checks; NSFW visibility is available
only in developer mode. Light/dark appearance and accent colors are independent:
the system accent option uses Android's dynamic palette on Android 12 and newer,
and falls back to Canalave colors on older versions. Downloads appear in the
Canalave album.

On Media / Browse, **+** submits selected device photos or videos, or a URL.
Manual device uploads start immediately, including when automatic backup is
paused. Photos are queued without approval; duplicate photos gain the selected
contributor. Keep the app open until the upload result appears. URL submissions
use Canalave's existing URL ingest: unsupported URLs are recorded for later, not
automatically captured.

To update without losing settings, install a release APK with the same package ID
and signing key as the installed app. A debug APK or an APK signed with another
key cannot update that installation. Android asks for permission and confirmation
before installing an update.

The progress display updates while the app is open. It shows the current scan,
upload progress, and counts queued for ingest or waiting for the delay. Between
scans it shows the last scan result or error, the Android job's scheduling state,
and its estimated earliest start. Android may delay scheduled work. Upload
progress reports bytes sent by the app; the server must still accept the upload.
The Ingest view shows the same backup status and Scan now control, device upload
progress, and the portal's server ingest, analysis, worker, and job statistics.

The delay starts after the app discovers and reads a photo or video. Modified files restart
the delay; deleted files are not uploaded. Background scans default to every six
hours; Settings can increase the interval. **Scan now** uses saved settings and
runs even while automatic uploads are paused; it preserves the photo delay and
does not change the automatic schedule or interval. The next scan may occur after the
photo's delay expires, and Android may delay work further, especially under
Samsung battery restrictions. The app only scans media available locally
through MediaStore. It checks content against Canalave before uploading and
rechecks accepted photos approximately daily. Matching archived or pending photos
gain the selected contributor without another upload or duplicate count. Failed
uploads are retried.

Uploads are queued with the selected contributor and require no approval, even
when ingest is stopped or paused. Media are grouped into `.tgz` uploads, normally
up to 128 MiB or 256 files per batch; larger individual files can use up to 2 GiB.
Transient status and upload failures are retried. An individual file that
cannot fit and unsupported formats are skipped and counted in the app status.
Archives are staged temporarily in the app's private cache. Removing or changing
the server address does not delete anything from Canalave.

Enable notifications when prompted to receive background backup error alerts;
notification settings remain available in the app. A certificate failure can be
resolved in Settings. **Download and install CA certificate** compares the
private portal's certificate with the independently authenticated fingerprint
from `serenegrace.io`. On Android 11 and later, select the saved certificate from
Downloads in Android's CA-certificate installation settings. Android requires
your confirmation. The server and public fingerprint route must be configured
first; during certificate rotation a mismatch is rejected. Bootstrapping an
untrusted HTTPS connection requires the pinned CA to be present in its TLS chain.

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
