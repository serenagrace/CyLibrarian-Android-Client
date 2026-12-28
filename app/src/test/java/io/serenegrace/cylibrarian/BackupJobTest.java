package io.serenegrace.cylibrarian;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowToast;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class BackupJobTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  public static final class Photos extends ContentProvider {
    boolean present = true;
    int count = 1;
    int videoCount;
    int queries;
    File file;

    @Override
    public boolean onCreate() {
      return true;
    }

    @Override
    public Cursor query(
        Uri uri, String[] projection, String selection, String[] args, String sort) {
      queries++;
      MatrixCursor cursor = new MatrixCursor(projection);
      boolean video = uri.getPath().contains("/video/");
      if (video && videoCount == 0) return cursor;
      if (present) {
        int first = "8".equals(uri.getLastPathSegment()) ? 8 : 7;
        int end = "7".equals(uri.getLastPathSegment()) || "8".equals(uri.getLastPathSegment())
            ? first + 1 : 7 + (video ? videoCount : count);
        for (int id = first; id < end; id++) {
        Object[] values = new Object[projection.length];
        for (int i = 0; i < projection.length; i++) {
          switch (projection[i]) {
            case MediaStore.Images.Media._ID:
              values[i] = (long) id;
              break;
            case MediaStore.Images.Media.DISPLAY_NAME:
              values[i] = video ? "clip.mp4" : count == 1 ? "photo.jpg" : "photo" + id + ".jpg";
              break;
            case MediaStore.Images.Media.BUCKET_ID:
              values[i] = "42";
              break;
            case MediaStore.Images.Media.SIZE:
              values[i] = 100L;
              break;
            case MediaStore.Images.Media.DATE_MODIFIED:
              values[i] = 1L;
              break;
            case MediaStore.Images.Media.DATE_ADDED:
              values[i] = 1L;
              break;
          }
        }
        cursor.addRow(values);
        }
      }
      return cursor;
    }

    @Override
    public String getType(Uri uri) {
      return "image/jpeg";
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode)
        throws java.io.FileNotFoundException {
      return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
      return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
      return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
      return 0;
    }
  }

  @Test
  @Config(sdk = 33)
  public void mediaPermissionsAreIndependent() {
    Context context = RuntimeEnvironment.getApplication();
    shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(
        Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO);
    assertFalse(BackupJob.hasAccess(context));
    shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.READ_MEDIA_VIDEO);
    assertTrue(BackupJob.hasAccess(context));
    assertTrue(BackupJob.hasVideoAccess(context));
    assertFalse(BackupJob.hasImageAccess(context));
  }

  @Test
  public void backgroundScanBatchesMultipleEligiblePhotosIntoOneArchive() throws Exception {
    Context context = RuntimeEnvironment.getApplication();
    shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions(Manifest.permission.READ_EXTERNAL_STORAGE);
    Photos provider = new Photos();
    provider.count = 2;
    provider.videoCount = 1;
    ProviderInfo info = new ProviderInfo();
    info.authority = "media";
    provider.attachInfo(context, info);
    provider.file = temporary.newFile("batch-scan.jpg");
    Files.write(provider.file.toPath(), new byte[100]);
    ShadowContentResolver.registerProviderInternal("media", provider);
    Settings settings = new Settings(context);
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse().setResponseCode(204)
          .addHeader("Set-Cookie", "__Secure-canalave=test; Path=/canalave; Secure"));
      server.enqueue(new MockResponse().setBody("{\"found\":false}"));
      server.enqueue(new MockResponse().setBody("{\"found\":false}"));
      server.enqueue(new MockResponse().setBody("{\"found\":false}"));
      server.enqueue(new MockResponse().setBody("{\"found\":true,\"queued\":true}"));
      server.start();
      settings.prefs.edit().clear().putBoolean("paused", false)
          .putString("origin", server.url("/").toString().replaceAll("/$", ""))
          .putString("contributor", "Tester").putLong("delay", 0)
          .putStringSet("albums", Collections.singleton("external:42")).commit();
      BackupJob job = Robolectric.buildService(BackupJob.class).create().get();
      Method scan = BackupJob.class.getDeclaredMethod(
          "scan", AtomicBoolean.class, long.class, boolean.class);
      scan.setAccessible(true);
      scan.invoke(job, new AtomicBoolean(), 0L, false);
      assertTrue(settings.prefs.getString("status", "").contains("3 queued for ingest"));
      assertEquals("/canalave/api/login", server.takeRequest(5, TimeUnit.SECONDS).getPath());
      assertEquals("/canalave/mobile/status", server.takeRequest(5, TimeUnit.SECONDS).getPath());
      assertEquals("/canalave/mobile/status", server.takeRequest(5, TimeUnit.SECONDS).getPath());
      assertEquals("/canalave/mobile/status", server.takeRequest(5, TimeUnit.SECONDS).getPath());
      okhttp3.mockwebserver.RecordedRequest upload = server.takeRequest(5, TimeUnit.SECONDS);
      assertEquals("/canalave/mobile/upload", upload.getPath());
      try (org.apache.commons.compress.archivers.tar.TarArchiveInputStream tar =
          new org.apache.commons.compress.archivers.tar.TarArchiveInputStream(
              new java.util.zip.GZIPInputStream(upload.getBody().inputStream()))) {
        assertEquals("photo7.jpg", tar.getNextEntry().getName());
        assertEquals(100, tar.readAllBytes().length);
        assertEquals("photo8.jpg", tar.getNextEntry().getName());
        assertEquals(100, tar.readAllBytes().length);
        assertEquals("clip.mp4", tar.getNextEntry().getName());
        assertEquals(100, tar.readAllBytes().length);
        assertNull(tar.getNextEntry());
      }
    } finally {
      settings.prefs.edit().clear().commit();
    }
  }

  @Test
  public void delayedDiscoveryDeletedPhotoAndPause() throws Exception {
    Context context = RuntimeEnvironment.getApplication();
    shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions(Manifest.permission.READ_EXTERNAL_STORAGE);
    Photos provider = new Photos();
    provider.videoCount = 1;
    ProviderInfo info = new ProviderInfo();
    info.authority = "media";
    provider.attachInfo(context, info);
    provider.file = temporary.newFile("photo.jpg");
    Files.write(provider.file.toPath(), new byte[100]);
    ShadowContentResolver.registerProviderInternal("media", provider);
    Settings settings = new Settings(context);
    settings
        .prefs
        .edit()
        .clear()
        .putBoolean("paused", false)
        .putString("origin", "https://127.0.0.1:1")
        .putString("contributor", "Tester")
        .putLong("delay", 10)
        .putStringSet("albums", Collections.singleton("external:42"))
        .commit();
    BackupJob job = Robolectric.buildService(BackupJob.class).create().get();
    Method scan = BackupJob.class.getDeclaredMethod(
        "scan", AtomicBoolean.class, long.class, boolean.class);
    scan.setAccessible(true);

    long next = (long) scan.invoke(job, new AtomicBoolean(), 0L, false);
    assertEquals(BackupPolicy.SCAN_INTERVAL, next);
    assertTrue(settings.prefs.getString("status", "").contains("2 waiting for delay"));
    try (PhotoDatabase database = new PhotoDatabase(context)) {
      assertTrue(database.observe("external:7", 100, 1, 1, -1, 0).firstSeen > 0);
      assertTrue(database.observe("external:video:7", 100, 1, 1, -1, 0).firstSeen > 0);
      database.getWritableDatabase().execSQL("UPDATE photos SET first_seen=0");
    }
    byte[] changed = new byte[100];
    Arrays.fill(changed, (byte) 1);
    Files.write(provider.file.toPath(), changed);
    scan.invoke(job, new AtomicBoolean(), 0L, false);
    try (PhotoDatabase database = new PhotoDatabase(context)) {
      assertTrue(database.observe("external:7", 100, 1, 1, -1, 0).firstSeen > 0);
      database.getWritableDatabase().execSQL("UPDATE photos SET first_seen=0");
    }
    provider.present = false;
    scan.invoke(job, new AtomicBoolean(), 0L, false);
    provider.present = true;
    int previous = provider.queries;
    settings.prefs.edit().putBoolean("paused", true).commit();
    scan.invoke(job, new AtomicBoolean(), 0L, false);
    assertEquals(previous, provider.queries);
  }

  @Test
  public void manualScanWhilePausedRespectsDelayAndUploadsEligiblePhoto() throws Exception {
    Context context = RuntimeEnvironment.getApplication();
    shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions(Manifest.permission.READ_EXTERNAL_STORAGE);
    Photos provider = new Photos();
    ProviderInfo info = new ProviderInfo();
    info.authority = "media";
    provider.attachInfo(context, info);
    provider.file = temporary.newFile("manual-scan.jpg");
    Files.write(provider.file.toPath(), new byte[100]);
    ShadowContentResolver.registerProviderInternal("media", provider);
    Settings settings = new Settings(context);
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse().setResponseCode(204)
          .addHeader("Set-Cookie", "__Secure-canalave=test; Path=/canalave; Secure"));
      server.enqueue(new MockResponse().setBody("{\"found\":false}"));
      server.enqueue(new MockResponse().setBody("{\"found\":true,\"queued\":true}"));
      server.start();
      settings.prefs.edit().clear().putBoolean("paused", true)
          .putString("origin", server.url("/").toString().replaceAll("/$", ""))
          .putString("contributor", "Tester").putLong("delay", 10)
          .putStringSet("albums", Collections.singleton("external:42")).commit();
      BackupJob job = Robolectric.buildService(BackupJob.class).create().get();
      Method scan = BackupJob.class.getDeclaredMethod(
          "scan", AtomicBoolean.class, long.class, boolean.class);
      scan.setAccessible(true);
      scan.invoke(job, new AtomicBoolean(), 0L, true);
      assertTrue(settings.prefs.getString("status", "").contains("1 waiting for delay"));
      assertEquals(0, server.getRequestCount());
      try (PhotoDatabase database = new PhotoDatabase(context)) {
        database.getWritableDatabase().execSQL("UPDATE photos SET first_seen=0");
      }
      scan.invoke(job, new AtomicBoolean(), 0L, true);
      assertTrue(settings.prefs.getString("status", "").contains("1 queued for ingest"));
      assertTrue(settings.prefs.getBoolean("paused", false));
      assertEquals("/canalave/api/login", server.takeRequest(5, TimeUnit.SECONDS).getPath());
      assertEquals("/canalave/mobile/status", server.takeRequest(5, TimeUnit.SECONDS).getPath());
      assertEquals("/canalave/mobile/upload", server.takeRequest(5, TimeUnit.SECONDS).getPath());
    } finally {
      settings.prefs.edit().clear().commit();
    }
  }

  @Test
  public void manualScanDoesNotChangeTheAutomaticJobOrInterval() {
    Context context = RuntimeEnvironment.getApplication();
    Settings settings = new Settings(context);
    settings.prefs.edit().clear().putBoolean("paused", false)
        .putLong("scan_interval_hours", 12).putLong("last_scan_start", System.currentTimeMillis())
        .commit();
    BackupJob.cancel(context);
    BackupJob.schedule(context, 0);
    long next = settings.prefs.getLong("next_scan_time", 0);
    long last = settings.prefs.getLong("last_scan_start", 0);
    assertTrue(BackupJob.scanNow(context));
    assertNotNull(context.getSystemService(android.app.job.JobScheduler.class)
        .getPendingJob(BackupJob.MANUAL_JOB_ID));
    assertTrue(BackupJob.isScheduled(context));
    assertEquals(next, settings.prefs.getLong("next_scan_time", 0));
    assertEquals(last, settings.prefs.getLong("last_scan_start", 0));
    assertEquals(12 * BackupPolicy.HOUR, BackupPolicy.scanInterval(settings));
    BackupJob.cancel(context);
    settings.prefs.edit().clear().commit();
  }

  @Test
  public void changedPhotoRestartsDelayAndServerChangeClearsChecks() {
    Context context = RuntimeEnvironment.getApplication();
    try (PhotoDatabase database = new PhotoDatabase(context)) {
      assertEquals(1000, database.observe("external:123", 10, 1, 1, -1, 1000).firstSeen);
      database.update("external:123", "digest", 2000, "https://old.example");
      assertEquals(1000, database.observe("external:123", 10, 1, 1, -1, 3000).firstSeen);
      assertEquals(
          "https://old.example",
          database.observe("external:123", 10, 1, 1, -1, 3000).checkedOrigin);
      database.clearChecks();
      assertEquals(0, database.observe("external:123", 10, 1, 1, -1, 3000).checked);
      PhotoDatabase.State changed = database.observe("external:123", 11, 2, 1, -1, 3000);
      assertEquals(3000, changed.firstSeen);
      assertNull(changed.digest);
      assertEquals(603000, BackupPolicy.due(changed.firstSeen, 10, changed.checked));
      database.update("external:123", "old", 4000, "https://old.example");
      database.changedContent("external:123", "new", 5000);
      PhotoDatabase.State contentChanged = database.observe("external:123", 11, 2, 1, -1, 6000);
      assertEquals(5000, contentChanged.firstSeen);
      assertEquals("new", contentChanged.digest);
      assertEquals(0, contentChanged.checked);
      assertNull(contentChanged.checkedOrigin);
      assertEquals(7000, database.observe("external:123", 11, 2, 1, 8, 7000).firstSeen);
    }
  }

  @Test
  public void changingContributorRechecksPreviouslySeenPhotos() throws Exception {
    Context context = RuntimeEnvironment.getApplication();
    Settings settings = new Settings(context);
    settings
        .prefs
        .edit()
        .clear()
        .putBoolean("paused", true)
        .putString("origin", "https://canalave.example")
        .putString("contributor", "First")
        .commit();
    try (PhotoDatabase database = new PhotoDatabase(context)) {
      database.observe("external:456", 10, 1, 1, -1, 1000);
      database.update("external:456", "digest", 2000, "https://canalave.example");
      SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
      Method save = SettingsActivity.class.getDeclaredMethod("save");
      save.setAccessible(true);
      save.invoke(activity);
      assertEquals(2000, database.observe("external:456", 10, 1, 1, -1, 3000).checked);
      Field contributor = SettingsActivity.class.getDeclaredField("contributor");
      contributor.setAccessible(true);
      ((EditText) contributor.get(activity)).setText("Second");
      save.invoke(activity);
      PhotoDatabase.State state = database.observe("external:456", 10, 1, 1, -1, 3000);
      assertEquals(0, state.checked);
      assertEquals(1000, state.firstSeen);
      assertEquals("digest", state.digest);
    }
  }

  @Test
  @Config(sdk = 30)
  public void settingsRespectSystemBarsAndExplainInvalidAddress() throws Exception {
    Context context = RuntimeEnvironment.getApplication();
    new Settings(context).prefs.edit().clear().commit();
    SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class).create().get();
    ViewGroup root = (ViewGroup) ((ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
    android.view.View shell = root.getChildAt(1);
    shell.dispatchApplyWindowInsets(
        new WindowInsets.Builder().setSystemWindowInsets(Insets.of(0, 80, 0, 40)).build());
    assertEquals(80, shell.getPaddingTop());
    assertEquals(40, shell.getPaddingBottom());
    Method save = SettingsActivity.class.getDeclaredMethod("save");
    save.setAccessible(true);
    save.invoke(activity);
    assertEquals("Enter a valid HTTPS address.", ShadowToast.getTextOfLatestToast());
    Field server = SettingsActivity.class.getDeclaredField("server");
    server.setAccessible(true);
    ((EditText) server.get(activity)).setText("not a valid host");
    save.invoke(activity);
    assertEquals("Enter a valid HTTPS address.", ShadowToast.getTextOfLatestToast());
  }

  @Test
  public void progressUpdatesWhileOpenAndPauseShowsLastResult() throws Exception {
    Context context = RuntimeEnvironment.getApplication();
    Settings settings = new Settings(context);
    settings.prefs.edit().clear().putBoolean("paused", false).commit();
    Field scanning = BackupJob.class.getDeclaredField("scanning");
    scanning.setAccessible(true);
    SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class).setup().get();
    Field statusField = SettingsActivity.class.getDeclaredField("status");
    statusField.setAccessible(true);
    TextView status = (TextView) statusField.get(activity);
    Field progressField = SettingsActivity.class.getDeclaredField("progress");
    progressField.setAccessible(true);
    ProgressBar bar = (ProgressBar) progressField.get(activity);
    try {
      scanning.setBoolean(null, true);
      settings
          .prefs
          .edit()
          .putString("progress", "Uploading (50%): 3 of 7 photos")
          .putInt("progress_current", 3)
          .putInt("progress_total", 7)
          .apply();
      shadowOf(Looper.getMainLooper()).idle();
      assertEquals("Uploading (50%): 3 of 7 photos", status.getText().toString());
      assertEquals(7, bar.getMax());
      assertEquals(2, bar.getProgress());
      settings.prefs.edit().putString("status", "Last scan: 2 checked").apply();
      settings.prefs.edit().putBoolean("paused", true).apply();
      shadowOf(Looper.getMainLooper()).idle();
      assertEquals("Paused.\nLast scan: 2 checked", status.getText().toString());
      scanning.setBoolean(null, false);
      settings.prefs.edit().putBoolean("paused", false).apply();
      shadowOf(Looper.getMainLooper()).idle();
      assertEquals("No scan running.\nLast scan: 2 checked", status.getText().toString());
    } finally {
      scanning.setBoolean(null, false);
      activity.finish();
    }
  }

  @Test
  public void showsActualScheduledJobAndPause() throws Exception {
    Context context = RuntimeEnvironment.getApplication();
    Settings settings = new Settings(context);
    settings.prefs.edit().clear().putBoolean("paused", false).commit();
    BackupJob.cancel(context);
    SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class).setup().get();
    Field field = SettingsActivity.class.getDeclaredField("scheduleStatus");
    field.setAccessible(true);
    TextView schedule = (TextView) field.get(activity);
    assertEquals("Background scheduling: no job scheduled.", schedule.getText().toString());
    BackupJob.schedule(context, 60_000);
    shadowOf(Looper.getMainLooper()).idle();
    assertTrue(schedule.getText().toString().contains("earliest"));
    assertTrue(schedule.getText().toString().contains("Android may delay"));
    settings.prefs.edit().putBoolean("paused", true).apply();
    BackupJob.cancel(context);
    shadowOf(Looper.getMainLooper()).idle();
    assertEquals("Background scheduling: paused.", schedule.getText().toString());
    activity.finish();
  }

  @Test
  public void intervalIsConfigurableAndNeverAllowsAnEarlyRescan() {
    Context context = RuntimeEnvironment.getApplication();
    Settings settings = new Settings(context);
    settings.prefs.edit().clear().putBoolean("paused", false)
        .putLong("scan_interval_hours", 12).putLong("last_scan_start", System.currentTimeMillis())
        .commit();
    BackupJob.schedule(context, 0);
    long remaining = settings.prefs.getLong("next_scan_time", 0) - System.currentTimeMillis();
    assertTrue(remaining > 12 * BackupPolicy.HOUR - 5000);
    assertEquals(12 * BackupPolicy.HOUR, BackupPolicy.scanInterval(settings));
    settings.prefs.edit().putLong("scan_interval_hours", 1).commit();
    assertEquals(BackupPolicy.SCAN_INTERVAL, BackupPolicy.scanInterval(settings));
    assertEquals(0, BackupPolicy.remaining(0, System.currentTimeMillis(), BackupPolicy.SCAN_INTERVAL));
    BackupJob.cancel(context);
  }

  @Test
  public void notificationIdentifiesExpiredCertificatesWithoutLeakingErrors() {
    assertTrue(BackupNotifications.message(new javax.net.ssl.SSLHandshakeException("secret"))
        .contains("certificate"));
    Exception expired = new javax.net.ssl.SSLHandshakeException("secret");
    expired.initCause(new java.security.cert.CertificateExpiredException());
    assertTrue(BackupNotifications.message(expired).contains("expired"));
    assertFalse(BackupNotifications.message(new java.io.IOException("secret")).contains("secret"));
  }

  @Test
  @Config(sdk = 33)
  public void backgroundFailureNotificationRequiresPermission() {
    Context context = RuntimeEnvironment.getApplication();
    android.app.NotificationManager manager =
        context.getSystemService(android.app.NotificationManager.class);
    BackupNotifications.clear(context);
    shadowOf(RuntimeEnvironment.getApplication())
        .denyPermissions(Manifest.permission.POST_NOTIFICATIONS);
    BackupNotifications.error(context, new java.io.IOException("private details"));
    assertTrue(shadowOf(manager).getAllNotifications().isEmpty());
    shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
    BackupNotifications.error(context, new java.io.IOException("private details"));
    assertEquals(1, shadowOf(manager).getAllNotifications().size());
    android.app.Notification notification = shadowOf(manager).getAllNotifications().get(0);
    assertFalse(notification.extras.getString(android.app.Notification.EXTRA_TEXT)
        .contains("private details"));
    assertNotNull(notification.contentIntent);
    BackupNotifications.clear(context);
  }
}
