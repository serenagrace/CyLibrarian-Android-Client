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
      if (present) {
        Object[] values = new Object[projection.length];
        for (int i = 0; i < projection.length; i++) {
          switch (projection[i]) {
            case MediaStore.Images.Media._ID:
              values[i] = 7L;
              break;
            case MediaStore.Images.Media.DISPLAY_NAME:
              values[i] = "photo.jpg";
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
  public void delayedDiscoveryDeletedPhotoAndPause() throws Exception {
    Context context = RuntimeEnvironment.getApplication();
    shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions(Manifest.permission.READ_EXTERNAL_STORAGE);
    Photos provider = new Photos();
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
    Method scan = BackupJob.class.getDeclaredMethod("scan", AtomicBoolean.class, long.class);
    scan.setAccessible(true);

    long next = (long) scan.invoke(job, new AtomicBoolean(), 0L);
    assertTrue(next > 590_000 && next <= 600_000);
    assertTrue(settings.prefs.getString("status", "").contains("1 waiting for delay"));
    try (PhotoDatabase database = new PhotoDatabase(context)) {
      assertTrue(database.observe("external:7", 100, 1, 1, -1, 0).firstSeen > 0);
      database.getWritableDatabase().execSQL("UPDATE photos SET first_seen=0");
    }
    byte[] changed = new byte[100];
    Arrays.fill(changed, (byte) 1);
    Files.write(provider.file.toPath(), changed);
    scan.invoke(job, new AtomicBoolean(), 0L);
    try (PhotoDatabase database = new PhotoDatabase(context)) {
      assertTrue(database.observe("external:7", 100, 1, 1, -1, 0).firstSeen > 0);
      database.getWritableDatabase().execSQL("UPDATE photos SET first_seen=0");
    }
    provider.present = false;
    scan.invoke(job, new AtomicBoolean(), 0L);
    provider.present = true;
    int previous = provider.queries;
    settings.prefs.edit().putBoolean("paused", true).commit();
    scan.invoke(job, new AtomicBoolean(), 0L);
    assertEquals(previous, provider.queries);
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
      MainActivity activity = Robolectric.buildActivity(MainActivity.class).create().get();
      Method save = MainActivity.class.getDeclaredMethod("save");
      save.setAccessible(true);
      save.invoke(activity);
      assertEquals(2000, database.observe("external:456", 10, 1, 1, -1, 3000).checked);
      Field contributor = MainActivity.class.getDeclaredField("contributor");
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
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).create().get();
    ScrollView scroll =
        (ScrollView) ((ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
    scroll.dispatchApplyWindowInsets(
        new WindowInsets.Builder().setSystemWindowInsets(Insets.of(0, 80, 0, 40)).build());
    assertEquals(80, scroll.getPaddingTop());
    assertEquals(40, scroll.getPaddingBottom());
    Method save = MainActivity.class.getDeclaredMethod("save");
    save.setAccessible(true);
    save.invoke(activity);
    assertEquals("Enter a valid HTTPS address.", ShadowToast.getTextOfLatestToast());
    Field server = MainActivity.class.getDeclaredField("server");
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
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    Field statusField = MainActivity.class.getDeclaredField("status");
    statusField.setAccessible(true);
    TextView status = (TextView) statusField.get(activity);
    Field progressField = MainActivity.class.getDeclaredField("progress");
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
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    Field field = MainActivity.class.getDeclaredField("scheduleStatus");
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
}
