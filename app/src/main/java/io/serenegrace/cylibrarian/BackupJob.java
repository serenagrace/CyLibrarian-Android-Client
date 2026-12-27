package io.serenegrace.cylibrarian;

import android.Manifest;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.MediaStore;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class BackupJob extends JobService {
  private static final int JOB_ID = 19721;
  private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
  private static volatile boolean scanning;
  private static long lastProgressUpdate;
  private static String lastProgressPhase = "";
  private final ConcurrentHashMap<JobParameters, AtomicBoolean> running = new ConcurrentHashMap<>();

  static boolean isScanning() {
    return scanning;
  }

  static boolean hasAccess(Context context) {
    String permission =
        Build.VERSION.SDK_INT >= 33
            ? Manifest.permission.READ_MEDIA_IMAGES
            : Manifest.permission.READ_EXTERNAL_STORAGE;
    return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
  }

  static void schedule(Context context, long delay) {
    JobScheduler scheduler = context.getSystemService(JobScheduler.class);
    long earliest = System.currentTimeMillis() + Math.max(0, delay);
    JobInfo info =
        new JobInfo.Builder(JOB_ID, new ComponentName(context, BackupJob.class))
            .setMinimumLatency(Math.max(0, delay))
            .setOverrideDeadline(Math.max(1000, delay + BackupPolicy.SCAN_INTERVAL))
            .setPersisted(true)
            .build();
    Settings settings = new Settings(context);
    if (scheduler.schedule(info) == JobScheduler.RESULT_SUCCESS) {
      settings.prefs.edit().putLong("next_scan_time", earliest).apply();
    } else {
      settings
          .prefs
          .edit()
          .remove("next_scan_time")
          .putString("status", "Android could not schedule the next scan.")
          .apply();
    }
  }

  static void cancel(Context context) {
    context.getSystemService(JobScheduler.class).cancel(JOB_ID);
    new Settings(context).prefs.edit().remove("next_scan_time").apply();
  }

  static boolean isScheduled(Context context) {
    return context.getSystemService(JobScheduler.class).getPendingJob(JOB_ID) != null;
  }

  @Override
  public boolean onStartJob(JobParameters params) {
    AtomicBoolean stopped = new AtomicBoolean();
    running.put(params, stopped);
    long revision = new Settings(this).prefs.getLong("revision", 0);
    EXECUTOR.execute(
        () -> {
          long next = BackupPolicy.SCAN_INTERVAL;
          Settings settings = new Settings(this);
          scanning = true;
          lastProgressUpdate = 0;
          lastProgressPhase = "";
          settings
              .prefs
              .edit()
              .putString("progress", "Starting scan...")
              .putInt("progress_current", 0)
              .putInt("progress_total", 0)
              .putLong("progress_update", System.currentTimeMillis())
              .remove("next_scan_time")
              .apply();
          try {
            next = scan(stopped, revision);
          } catch (Exception error) {
            if (!stopped.get()) {
              String message = error.getMessage();
              if (message == null || !message.startsWith("Canalave returned HTTP "))
                message = error.getClass().getSimpleName();
              if (settings.prefs.getLong("revision", 0) == revision)
                settings.prefs.edit().putString("status", "Backup error: " + message).apply();
            }
          } finally {
            running.remove(params);
            if (stopped.get()
                && !settings.prefs.getBoolean("paused", true)
                && settings.prefs.getLong("revision", 0) == revision) {
              settings
                  .prefs
                  .edit()
                  .remove("next_scan_time")
                  .putString("status", "Scan interrupted; Android will retry.")
                  .apply();
            }
            scanning = false;
            settings.prefs.edit().remove("progress").apply();
            jobFinished(params, false);
            if (!stopped.get()
                && !settings.prefs.getBoolean("paused", true)
                && settings.prefs.getLong("revision", 0) == revision) schedule(this, next);
          }
        });
    return true;
  }

  @Override
  public boolean onStopJob(JobParameters params) {
    AtomicBoolean stopped = running.get(params);
    if (stopped != null) stopped.set(true);
    return true;
  }

  private static final class Photo {
    long id, size, modified, added, generation;
    String name, bucket;
    Gallery.Volume volume;

    Uri uri() {
      return ContentUris.withAppendedId(volume.images, id);
    }

    String key() {
      return volume.name + ":" + id;
    }
  }

  private boolean allowed(Settings settings, Photo photo, AtomicBoolean stopped, long revision) {
    return !stopped.get()
        && settings.prefs.getLong("revision", 0) == revision
        && !settings.prefs.getBoolean("paused", true)
        && settings.prefs.getStringSet("albums", Collections.emptySet()).contains(photo.bucket);
  }

  private ArrayList<Photo> photos(Set<String> albums) {
    ArrayList<Photo> photos = new ArrayList<>();
    ArrayList<String> projection = new ArrayList<>();
    Collections.addAll(
        projection,
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DISPLAY_NAME,
        MediaStore.Images.Media.BUCKET_ID,
        MediaStore.Images.Media.SIZE,
        MediaStore.Images.Media.DATE_MODIFIED,
        MediaStore.Images.Media.DATE_ADDED);
    if (Build.VERSION.SDK_INT >= 30) projection.add(MediaStore.Images.Media.GENERATION_MODIFIED);
    String[] columns = projection.toArray(new String[0]);
    String selection =
        Build.VERSION.SDK_INT >= 29 ? MediaStore.Images.Media.IS_PENDING + "=0" : null;
    for (Gallery.Volume volume : Gallery.volumes(this)) {
      try (Cursor cursor =
          getContentResolver().query(volume.images, columns, selection, null, null)) {
        if (cursor == null) throw new IllegalStateException("MediaStore unavailable");
        while (cursor.moveToNext()) {
          Photo photo = new Photo();
          photo.id = cursor.getLong(0);
          photo.name = cursor.getString(1);
          String bucket = cursor.getString(2);
          photo.bucket = bucket == null ? null : volume.bucket(bucket);
          photo.volume = volume;
          photo.size = cursor.getLong(3);
          photo.modified = cursor.getLong(4);
          photo.added = cursor.getLong(5);
          photo.generation = Build.VERSION.SDK_INT >= 30 ? cursor.getLong(6) : -1;
          if (photo.name != null
              && photo.bucket != null
              && photo.size > 0
              && albums.contains(photo.bucket)) photos.add(photo);
        }
      }
    }
    return photos;
  }

  private boolean unchanged(Photo photo) {
    ArrayList<String> projection = new ArrayList<>();
    Collections.addAll(
        projection,
        MediaStore.Images.Media.SIZE,
        MediaStore.Images.Media.DATE_MODIFIED,
        MediaStore.Images.Media.DATE_ADDED,
        MediaStore.Images.Media.BUCKET_ID);
    if (Build.VERSION.SDK_INT >= 30) projection.add(MediaStore.Images.Media.GENERATION_MODIFIED);
    String[] columns = projection.toArray(new String[0]);
    try (Cursor cursor = getContentResolver().query(photo.uri(), columns, null, null, null)) {
      return cursor != null
          && cursor.moveToFirst()
          && cursor.getLong(0) == photo.size
          && cursor.getLong(1) == photo.modified
          && cursor.getLong(2) == photo.added
          && cursor.getString(3) != null
          && photo.bucket.equals(photo.volume.bucket(cursor.getString(3)))
          && (Build.VERSION.SDK_INT < 30 || cursor.getLong(4) == photo.generation);
    }
  }

  private boolean supported(Photo photo) {
    String name = photo.name.toLowerCase(Locale.ROOT);
    String[] extensions = {
      ".jpg", ".jpeg", ".jfif", ".png", ".gif", ".webp", ".bmp", ".tif", ".tiff", ".heic", ".heif",
      ".avif", ".crw", ".svg"
    };
    if (photo.size > 100L * 1024 * 1024 || photo.name.getBytes(StandardCharsets.UTF_8).length > 160)
      return false;
    for (String extension : extensions) if (name.endsWith(extension)) return true;
    return false;
  }

  private String digest(Photo photo, Settings settings, AtomicBoolean stopped, long revision)
      throws Exception {
    MessageDigest hash = MessageDigest.getInstance("SHA-256");
    try (InputStream input = getContentResolver().openInputStream(photo.uri())) {
      if (input == null) throw new IOException("Photo unavailable");
      byte[] buffer = new byte[65536];
      int n;
      while ((n = input.read(buffer)) != -1) {
        if (!allowed(settings, photo, stopped, revision)) throw new IOException("Backup paused");
        hash.update(buffer, 0, n);
      }
    }
    StringBuilder text = new StringBuilder();
    for (byte value : hash.digest()) text.append(String.format(Locale.ROOT, "%02x", value & 0xff));
    return text.toString();
  }

  private long scan(AtomicBoolean stopped, long revision) throws Exception {
    Settings settings = new Settings(this);
    if (settings.prefs.getBoolean("paused", true)) return BackupPolicy.SCAN_INTERVAL;
    if (!hasAccess(this)) {
      settings
          .prefs
          .edit()
          .putString("status", "Allow access to all photos to start backup.")
          .apply();
      return BackupPolicy.SCAN_INTERVAL;
    }
    String origin = settings.prefs.getString("origin", "");
    String contributor = settings.prefs.getString("contributor", "");
    long delay = settings.prefs.getLong("delay", 10);
    Set<String> albums =
        new HashSet<>(settings.prefs.getStringSet("albums", Collections.emptySet()));
    if (origin.isEmpty() || contributor.isEmpty() || albums.isEmpty()) {
      settings
          .prefs
          .edit()
          .putString("status", "Configure the server, contributor, and albums.")
          .apply();
      return BackupPolicy.SCAN_INTERVAL;
    }
    long next = BackupPolicy.SCAN_INTERVAL;
    int checked = 0, queued = 0, waiting = 0, unsupported = 0;
    ArchiveApi api = null;
    ArrayList<Photo> photos = photos(albums);
    int total = photos.size(), visited = 0;
    try (PhotoDatabase database = new PhotoDatabase(this)) {
      for (Photo photo : photos) {
        if (stopped.get()
            || settings.prefs.getBoolean("paused", true)
            || settings.prefs.getLong("revision", 0) != revision) break;
        visited++;
        showProgress(settings, revision, "Checking photos", visited, total, queued, waiting);
        long now = System.currentTimeMillis();
        PhotoDatabase.State state =
            database.observe(
                photo.key(), photo.size, photo.modified, photo.added, photo.generation, now);
        if (!supported(photo)) {
          unsupported++;
          continue;
        }
        if (state.digest == null) {
          if (!allowed(settings, photo, stopped, revision) || !unchanged(photo)) continue;
          String initial;
          try {
            initial = digest(photo, settings, stopped, revision);
          } catch (FileNotFoundException missing) {
            continue;
          }
          if (!allowed(settings, photo, stopped, revision) || !unchanged(photo)) continue;
          now = System.currentTimeMillis();
          database.changedContent(photo.key(), initial, now);
          state = new PhotoDatabase.State(now, initial, 0, null);
        }
        long due =
            BackupPolicy.due(
                state.firstSeen, delay, origin.equals(state.checkedOrigin) ? state.checked : 0);
        if (due > now) {
          if (state.checked == 0 || !origin.equals(state.checkedOrigin)) waiting++;
          next = Math.min(next, Math.max(1000, due - now));
          continue;
        }
        if (!allowed(settings, photo, stopped, revision) || !unchanged(photo)) continue;
        String hash;
        try {
          hash = digest(photo, settings, stopped, revision);
        } catch (FileNotFoundException missing) {
          continue;
        }
        if (!allowed(settings, photo, stopped, revision) || !unchanged(photo)) continue;
        if (state.digest != null && !state.digest.equals(hash)) {
          database.changedContent(photo.key(), hash, System.currentTimeMillis());
          waiting++;
          next = Math.min(next, Math.max(1000, delay * 60_000L));
          continue;
        }
        if (api == null) {
          api = new ArchiveApi(origin, settings.password());
          api.login();
        }
        if (!api.found(hash, contributor)) {
          if (!allowed(settings, photo, stopped, revision) || !unchanged(photo)) continue;
          final int current = visited, queuedCount = queued, waitingCount = waiting;
          final int[] percent = {-1};
          showProgress(
              settings, revision, "Uploading (0%)", current, total, queuedCount, waitingCount);
          if (api.upload(
              getContentResolver(),
              photo.uri(),
              photo.name,
              contributor,
              hash,
              () -> allowed(settings, photo, stopped, revision),
              bytes -> {
                int value = (int) Math.min(100, bytes * 100 / photo.size);
                if (value != percent[0]) {
                  percent[0] = value;
                  showProgress(
                      settings,
                      revision,
                      "Uploading (" + value + "%)",
                      current,
                      total,
                      queuedCount,
                      waitingCount);
                }
              })) {
            queued++;
          }
        }
        if (allowed(settings, photo, stopped, revision) && unchanged(photo))
          database.update(photo.key(), hash, System.currentTimeMillis(), origin);
        checked++;
      }
    }
    if (!stopped.get() && settings.prefs.getLong("revision", 0) == revision)
      settings
          .prefs
          .edit()
          .putString(
              "status",
              "Last scan: "
                  + checked
                  + " checked, "
                  + queued
                  + " sent for approval, "
                  + waiting
                  + " waiting for delay, "
                  + unsupported
                  + " unsupported or over 100 MiB.")
          .apply();
    return next;
  }

  private static void showProgress(
      Settings settings,
      long revision,
      String phase,
      int current,
      int total,
      int queued,
      int waiting) {
    if (settings.prefs.getLong("revision", 0) != revision
        || settings.prefs.getBoolean("paused", true)) return;
    long now = SystemClock.elapsedRealtime();
    String category = phase.startsWith("Uploading") ? "upload" : "scan";
    if (category.equals(lastProgressPhase) && now - lastProgressUpdate < 250) return;
    lastProgressPhase = category;
    lastProgressUpdate = now;
    settings
        .prefs
        .edit()
        .putString(
            "progress",
            phase
                + ": "
                + current
                + " of "
                + total
                + " photos\n"
                + queued
                + " sent for approval, "
                + waiting
                + " waiting for delay")
        .putInt("progress_current", current)
        .putInt("progress_total", total)
        .apply();
  }
}
