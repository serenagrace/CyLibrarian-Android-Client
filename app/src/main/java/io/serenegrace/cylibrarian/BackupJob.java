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
  static final int MANUAL_JOB_ID = 19722;
  private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
  private static final AtomicBoolean SCAN_CLAIM = new AtomicBoolean();
  private static volatile boolean scanning;
  private static volatile boolean manualScanning;
  private static long lastProgressUpdate;
  private static String lastProgressPhase = "";
  private final ConcurrentHashMap<JobParameters, AtomicBoolean> running = new ConcurrentHashMap<>();

  static boolean isScanning() {
    return scanning;
  }

  static boolean isManualScanning() {
    return scanning && manualScanning;
  }

  static String errorMessage(Exception error) {
    String message = error.getMessage();
    if (error instanceof ArchiveApi.BackupTimeout
        || (message != null && message.startsWith("Canalave returned HTTP "))) return message;
    return error.getClass().getSimpleName();
  }

  static boolean hasAccess(Context context) {
    return hasImageAccess(context) || hasVideoAccess(context);
  }

  static boolean hasImageAccess(Context context) {
    return context.checkSelfPermission(Build.VERSION.SDK_INT >= 33
        ? Manifest.permission.READ_MEDIA_IMAGES : Manifest.permission.READ_EXTERNAL_STORAGE)
        == PackageManager.PERMISSION_GRANTED;
  }

  static boolean hasVideoAccess(Context context) {
    return context.checkSelfPermission(Build.VERSION.SDK_INT >= 33
        ? Manifest.permission.READ_MEDIA_VIDEO : Manifest.permission.READ_EXTERNAL_STORAGE)
        == PackageManager.PERMISSION_GRANTED;
  }

  static void schedule(Context context, long delay) {
    JobScheduler scheduler = context.getSystemService(JobScheduler.class);
    Settings settings = new Settings(context);
    long now = System.currentTimeMillis();
    delay = Math.max(delay, BackupPolicy.remaining(
        settings.prefs.getLong("last_scan_start", 0), now, BackupPolicy.scanInterval(settings)));
    long earliest = now + Math.max(0, delay);
    JobInfo info =
        new JobInfo.Builder(JOB_ID, new ComponentName(context, BackupJob.class))
            .setMinimumLatency(Math.max(0, delay))
            .setOverrideDeadline(Math.max(1000, delay + BackupPolicy.SCAN_INTERVAL))
            .setPersisted(true)
            .build();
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
    JobScheduler scheduler = context.getSystemService(JobScheduler.class);
    scheduler.cancel(JOB_ID);
    scheduler.cancel(MANUAL_JOB_ID);
    new Settings(context).prefs.edit().remove("next_scan_time").apply();
  }

  static boolean scanNow(Context context) {
    if (SCAN_CLAIM.get()) return false;
    JobInfo.Builder builder =
        new JobInfo.Builder(MANUAL_JOB_ID, new ComponentName(context, BackupJob.class))
            .setOverrideDeadline(0);
    if (Build.VERSION.SDK_INT >= 28) builder.setImportantWhileForeground(true);
    return context.getSystemService(JobScheduler.class).schedule(builder.build())
        == JobScheduler.RESULT_SUCCESS;
  }

  static boolean isScheduled(Context context) {
    return context.getSystemService(JobScheduler.class).getPendingJob(JOB_ID) != null;
  }

  @Override
  public boolean onStartJob(JobParameters params) {
    Settings initial = new Settings(this);
    boolean manual = params.getJobId() == MANUAL_JOB_ID;
    if (!manual && initial.prefs.getBoolean("paused", true)) return false;
    long now = System.currentTimeMillis();
    if (!manual && BackupPolicy.remaining(initial.prefs.getLong("last_scan_start", 0), now,
        BackupPolicy.scanInterval(initial)) > 0) {
      schedule(this, 0);
      return false;
    }
    if (!SCAN_CLAIM.compareAndSet(false, true)) {
      if (!manual) schedule(this, 60_000);
      return false;
    }
    if (!manual) initial.prefs.edit().putLong("last_scan_start", now).commit();
    AtomicBoolean stopped = new AtomicBoolean();
    running.put(params, stopped);
    long revision = new Settings(this).prefs.getLong("revision", 0);
    EXECUTOR.execute(
        () -> {
          Settings settings = new Settings(this);
          long next = BackupPolicy.scanInterval(settings);
          manualScanning = manual;
          scanning = true;
          lastProgressUpdate = 0;
          lastProgressPhase = "";
          android.content.SharedPreferences.Editor progress = settings
              .prefs
              .edit()
              .putString("progress", "Starting scan...")
              .putInt("progress_current", 0)
              .putInt("progress_total", 0)
              .putLong("progress_update", System.currentTimeMillis());
          if (!manual) progress.remove("next_scan_time");
          progress.apply();
          try {
            next = scan(stopped, revision, manual);
          } catch (Exception error) {
            if (!stopped.get()) {
              if (settings.prefs.getLong("revision", 0) == revision)
                settings.prefs.edit().putString("status", "Backup error: " + errorMessage(error)).apply();
              if ((manual || !settings.prefs.getBoolean("paused", true))
                  && settings.prefs.getLong("revision", 0) == revision)
                BackupNotifications.error(this, error);
            }
          } finally {
            running.remove(params);
            if (!manual && stopped.get()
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
            manualScanning = false;
            SCAN_CLAIM.set(false);
            settings.prefs.edit().remove("progress").apply();
            jobFinished(params, false);
            if (!manual && !stopped.get()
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
    boolean video;

    Uri uri() {
      return ContentUris.withAppendedId(video ? volume.videos : volume.images, id);
    }

    String key() {
      return volume.name + (video ? ":video:" : ":") + id;
    }
  }

  private boolean allowed(
      Settings settings, Photo photo, AtomicBoolean stopped, long revision, boolean manual) {
    return !stopped.get()
        && settings.prefs.getLong("revision", 0) == revision
        && (manual || !settings.prefs.getBoolean("paused", true))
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
      for (boolean video : new boolean[] {false, true}) {
        if (video ? !hasVideoAccess(this) : !hasImageAccess(this)) continue;
      try (Cursor cursor =
          getContentResolver().query(video ? volume.videos : volume.images, columns, selection, null, null)) {
        if (cursor == null) throw new IllegalStateException("MediaStore unavailable");
        while (cursor.moveToNext()) {
          Photo photo = new Photo();
          photo.id = cursor.getLong(0);
          photo.name = cursor.getString(1);
          String bucket = cursor.getString(2);
          photo.bucket = bucket == null ? null : volume.bucket(bucket);
          photo.volume = volume;
          photo.video = video;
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
    return photo.size <= BatchUpload.MAX_BYTES && BatchUpload.mediaName(photo.name);
  }

  private String digest(
      Photo photo, Settings settings, AtomicBoolean stopped, long revision, boolean manual)
      throws Exception {
    MessageDigest hash = MessageDigest.getInstance("SHA-256");
    try (InputStream input = getContentResolver().openInputStream(photo.uri())) {
      if (input == null) throw new IOException("Photo unavailable");
      byte[] buffer = new byte[65536];
      int n;
      while ((n = input.read(buffer)) != -1) {
        if (!allowed(settings, photo, stopped, revision, manual)) throw new IOException("Backup paused");
        hash.update(buffer, 0, n);
      }
    }
    StringBuilder text = new StringBuilder();
    for (byte value : hash.digest()) text.append(String.format(Locale.ROOT, "%02x", value & 0xff));
    return text.toString();
  }

  private long scan(AtomicBoolean stopped, long revision, boolean manual) throws Exception {
    Settings settings = new Settings(this);
    long interval = BackupPolicy.scanInterval(settings);
    if (!manual && settings.prefs.getBoolean("paused", true)) return interval;
    if (!hasAccess(this)) {
      settings
          .prefs
          .edit()
          .putString("status", "Allow access to photos or videos to start backup.")
          .apply();
      BackupNotifications.problem(this, "Allow access to photos or videos to resume backup.");
      return interval;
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
      BackupNotifications.problem(this, "Configure the server, contributor, and albums.");
      return interval;
    }
    int[] counts = {0, 0};
    int waiting = 0, unsupported = 0, failed = 0;
    ArchiveApi api = null;
    ArrayList<BatchUpload.Item> pending = new ArrayList<>();
    ArrayList<Photo> photos = photos(albums);
    int total = photos.size(), visited = 0;
    try (PhotoDatabase database = new PhotoDatabase(this)) {
      for (Photo photo : photos) {
        if (stopped.get()
            || (!manual && settings.prefs.getBoolean("paused", true))
            || settings.prefs.getLong("revision", 0) != revision) break;
        visited++;
        showProgress(settings, revision, manual, "Checking media", visited, total, counts[1], waiting);
        long now = System.currentTimeMillis();
        PhotoDatabase.State state =
            database.observe(
                photo.key(), photo.size, photo.modified, photo.added, photo.generation, now);
        if (!supported(photo)) {
          unsupported++;
          continue;
        }
        if (state.digest == null) {
          if (!allowed(settings, photo, stopped, revision, manual) || !unchanged(photo)) continue;
          String initial;
          try {
            initial = digest(photo, settings, stopped, revision, manual);
          } catch (FileNotFoundException missing) {
            continue;
          }
          if (!allowed(settings, photo, stopped, revision, manual) || !unchanged(photo)) continue;
          now = System.currentTimeMillis();
          database.changedContent(photo.key(), initial, now);
          state = new PhotoDatabase.State(now, initial, 0, null);
        }
        long due =
            BackupPolicy.due(
                state.firstSeen, delay, origin.equals(state.checkedOrigin) ? state.checked : 0);
        if (due > now) {
          if (state.checked == 0 || !origin.equals(state.checkedOrigin)) waiting++;
          continue;
        }
        if (!allowed(settings, photo, stopped, revision, manual) || !unchanged(photo)) continue;
        String hash;
        try {
          hash = digest(photo, settings, stopped, revision, manual);
        } catch (FileNotFoundException missing) {
          continue;
        }
        if (!allowed(settings, photo, stopped, revision, manual) || !unchanged(photo)) continue;
        if (state.digest != null && !state.digest.equals(hash)) {
          database.changedContent(photo.key(), hash, System.currentTimeMillis());
          waiting++;
          continue;
        }
        if (api == null) {
          api = new ArchiveApi(origin, settings.password());
          api.login();
        }
        if (api.found(hash, contributor)) {
          if (allowed(settings, photo, stopped, revision, manual) && unchanged(photo))
            database.update(photo.key(), hash, System.currentTimeMillis(), origin);
          counts[0]++;
        } else if (allowed(settings, photo, stopped, revision, manual) && unchanged(photo)) {
          pending.add(new BatchUpload.Item(photo.uri(), photo.name, hash, photo.size,
              () -> allowed(settings, photo, stopped, revision, manual) && unchanged(photo),
              queued -> {
                if (allowed(settings, photo, stopped, revision, manual) && unchanged(photo))
                  database.update(photo.key(), hash, System.currentTimeMillis(), origin);
                counts[0]++;
                if (queued) counts[1]++;
              }));
        }
      }
      if (!pending.isEmpty() && api != null) {
        final int waitingCount = waiting;
        showProgress(settings, revision, manual, "Preparing upload", total, total, counts[1], waiting);
        BatchUpload.Result result = BatchUpload.upload(this, api, contributor, pending,
            () -> !stopped.get()
                && (manual || !settings.prefs.getBoolean("paused", true))
                && settings.prefs.getLong("revision", 0) == revision,
            bytes -> {
              long[] upload = UploadProgress.snapshot();
              int percent = upload[1] == 0 ? 0 : (int) Math.min(100, upload[0] * 100 / upload[1]);
              showProgress(settings, revision, manual, "Uploading (" + percent + "%)",
                  total, total, counts[1], waitingCount);
            });
        failed = result.failed;
      }
    }
    if (!stopped.get() && (manual || !settings.prefs.getBoolean("paused", true))
        && settings.prefs.getLong("revision", 0) == revision) {
      boolean fullAccess = hasImageAccess(this) && hasVideoAccess(this);
      if (fullAccess) BackupNotifications.clear(this);
      else BackupNotifications.problem(this, "Allow access to all photos and videos to back up both.");
      settings
          .prefs
          .edit()
          .putString(
              "status",
              "Last scan: "
                  + counts[0]
                  + " checked, "
                  + counts[1]
                  + " queued for ingest, "
                  + waiting
                  + " waiting for delay, "
                  + unsupported
                  + " unsupported or over 2 GiB, "
                  + failed
                  + " could not be uploaded."
                  + (fullAccess ? "" : " Allow access to all photos and videos to back up both."))
          .apply();
    }
    return interval;
  }

  private static void showProgress(
      Settings settings,
      long revision,
      boolean manual,
      String phase,
      int current,
      int total,
      int queued,
      int waiting) {
    if (settings.prefs.getLong("revision", 0) != revision
        || (!manual && settings.prefs.getBoolean("paused", true))) return;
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
                + " files\n"
                + queued
                + " queued for ingest, "
                + waiting
                + " waiting for delay")
        .putInt("progress_current", current)
        .putInt("progress_total", total)
        .apply();
  }
}
