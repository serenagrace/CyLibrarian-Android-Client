package io.serenegrace.cylibrarian;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class PreviewDiskCache {
  private static final long MAX_BYTES = 512L * 1024 * 1024;
  private static final long MAX_AGE = 30L * 24 * 60 * 60 * 1000;
  private static final Object LOCK = new Object();
  private static final Map<String, Long> SIZES = new HashMap<>();
  private final File directory;
  private final long maxBytes;
  private final long maxAge;

  PreviewDiskCache(File cacheDir) {
    this(cacheDir, MAX_BYTES, MAX_AGE);
  }

  PreviewDiskCache(File cacheDir, long maxBytes, long maxAge) {
    directory = new File(cacheDir, "archive-previews");
    this.maxBytes = maxBytes;
    this.maxAge = maxAge;
  }

  private File file(String key) throws Exception {
    byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
    StringBuilder name = new StringBuilder();
    for (byte value : digest) name.append(String.format(Locale.ROOT, "%02x", value & 0xff));
    return new File(directory, name + ".png");
  }

  Bitmap get(String key) {
    try {
      File entry = file(key);
      if (!entry.isFile()) return null;
      if (System.currentTimeMillis() - entry.lastModified() > maxAge) {
        synchronized (LOCK) {
          if (!entry.isFile()) return null;
          if (System.currentTimeMillis() - entry.lastModified() > maxAge) {
            remove(entry);
            return null;
          }
        }
      }
      Bitmap bitmap = BitmapFactory.decodeFile(entry.getAbsolutePath());
      if (bitmap == null) {
        synchronized (LOCK) {
          bitmap = BitmapFactory.decodeFile(entry.getAbsolutePath());
          if (bitmap == null) remove(entry);
        }
      }
      if (bitmap != null) entry.setLastModified(System.currentTimeMillis());
      return bitmap;
    } catch (Exception ignored) {
      return null;
    }
  }

  void put(String key, Bitmap bitmap) {
    File temporary = null;
    try {
      if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) return;
      temporary = File.createTempFile("preview-", ".tmp", directory);
      try (FileOutputStream output = new FileOutputStream(temporary)) {
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) return;
      }
      synchronized (LOCK) {
        String path = directory.getAbsolutePath();
        File entry = file(key);
        long previous = entry.length();
        long written = temporary.length();
        if (!temporary.renameTo(entry)) return;
        Long known = SIZES.get(path);
        long size = known == null ? size() : Math.max(0, known - previous) + written;
        SIZES.put(path, size);
        if (size > maxBytes) trim();
      }
    } catch (Exception ignored) {
    } finally {
      if (temporary != null) temporary.delete();
    }
  }

  private void remove(File entry) {
    long bytes = entry.length();
    if (entry.delete()) {
      String path = directory.getAbsolutePath();
      Long size = SIZES.get(path);
      if (size != null) SIZES.put(path, Math.max(0, size - bytes));
    }
  }

  private long size() {
    File[] entries = directory.listFiles((dir, name) -> name.endsWith(".png"));
    if (entries == null) return 0;
    long size = 0;
    for (File entry : entries) size += entry.length();
    return size;
  }

  private void trim() {
    File[] entries = directory.listFiles((dir, name) -> name.endsWith(".png"));
    if (entries == null) return;
    Arrays.sort(entries, Comparator.comparingLong(File::lastModified));
    long size = 0;
    for (File entry : entries) size += entry.length();
    for (File entry : entries) {
      if (size <= maxBytes) break;
      long bytes = entry.length();
      if (entry.delete()) size -= bytes;
    }
    SIZES.put(directory.getAbsolutePath(), size);
  }
}
