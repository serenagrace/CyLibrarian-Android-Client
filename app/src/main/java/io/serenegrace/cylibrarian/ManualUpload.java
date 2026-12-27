package io.serenegrace.cylibrarian;

import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.widget.Toast;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

final class ManualUpload {
  private static final AtomicBoolean running = new AtomicBoolean();

  static void start(Context context, Intent data) {
    Context app = context.getApplicationContext();
    Settings settings = new Settings(app);
    String origin = settings.prefs.getString("origin", "");
    String contributor = settings.prefs.getString("contributor", "");
    if (origin.isEmpty() || contributor.isEmpty()) {
      Toast.makeText(app, "Configure the server and contributor in Settings first.", Toast.LENGTH_LONG).show();
      return;
    }
    LinkedHashSet<Uri> selected = new LinkedHashSet<>();
    ClipData clip = data.getClipData();
    if (clip != null) {
      for (int i = 0; i < clip.getItemCount(); i++) {
        Uri uri = clip.getItemAt(i).getUri();
        if (uri != null && "content".equals(uri.getScheme())) selected.add(uri);
      }
    }
    if (data.getData() != null && "content".equals(data.getData().getScheme())) selected.add(data.getData());
    if (selected.isEmpty()) return;
    if (!running.compareAndSet(false, true)) {
      Toast.makeText(app, "A manual upload is already running.", Toast.LENGTH_LONG).show();
      return;
    }
    Toast.makeText(app, "Uploading selected photos. Keep Canalave open until finished.", Toast.LENGTH_LONG).show();
    new Thread(() -> {
      int[] result;
      try {
        ArchiveApi api = new ArchiveApi(origin, settings.password());
        api.login();
        result = upload(app, new ArrayList<>(selected), api, contributor);
      } catch (Exception error) {
        result = new int[] {0, 0, selected.size()};
      } finally {
        running.set(false);
      }
      int[] counts = result;
      new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(app,
          "Manual upload: " + counts[0] + " queued, " + counts[1]
              + " already present, " + counts[2] + " failed.",
          Toast.LENGTH_LONG).show());
    }, "manual-photo-upload").start();
  }

  static int[] upload(Context context, List<Uri> uris, ArchiveApi api, String contributor) {
    int[] counts = new int[3];
    ContentResolver resolver = context.getContentResolver();
    ArrayList<BatchUpload.Item> items = new ArrayList<>();
    for (Uri uri : uris) {
      try {
        String name = filename(resolver, uri);
        if (!BatchUpload.imageName(name)) continue;
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        long size = 0;
        try (InputStream input = resolver.openInputStream(uri)) {
          if (input == null) throw new IOException("Photo unavailable.");
          byte[] buffer = new byte[65536];
          int n;
          while ((n = input.read(buffer)) != -1) {
            size += n;
            if (size > BatchUpload.MAX_BYTES) throw new IOException("Photo too large.");
            hash.update(buffer, 0, n);
          }
        }
        if (size == 0) throw new IOException("Photo is empty.");
        StringBuilder digest = new StringBuilder();
        for (byte value : hash.digest()) digest.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        if (api.found(digest.toString(), contributor)) {
          counts[1]++;
        } else {
          long photoSize = size;
          items.add(new BatchUpload.Item(uri, name, digest.toString(), photoSize, () -> true,
              queued -> counts[queued ? 0 : 1]++));
        }
      } catch (Exception error) {
        // The remaining count is reported as failed below.
      }
    }
    try {
      BatchUpload.upload(context, api, contributor, items, () -> true, bytes -> {});
    } catch (Exception error) {
      // Photos already accepted retain their successful counts.
    }
    counts[2] = uris.size() - counts[0] - counts[1];
    return counts;
  }

  private static String filename(ContentResolver resolver, Uri uri) throws IOException {
    try (Cursor cursor = resolver.query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
      if (cursor == null || !cursor.moveToFirst()) throw new IOException("Photo name unavailable.");
      String name = cursor.getString(0);
      if (name == null || name.isEmpty() || name.contains("/") || name.contains("\\")
          || name.getBytes(StandardCharsets.UTF_8).length > 160)
        throw new IOException("Invalid photo name.");
      return name;
    }
  }
}
