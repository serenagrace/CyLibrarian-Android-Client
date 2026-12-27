package io.serenegrace.cylibrarian;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.zip.GZIPOutputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;

final class BatchUpload {
  static final long MAX_BYTES = 2L * 1024 * 1024 * 1024;
  private static final long RAW_TARGET = 128L * 1024 * 1024;
  private static final int MAX_BATCH_ITEMS = 256;
  private static final String[] EXTENSIONS = {
      ".jpg", ".jpeg", ".jfif", ".png", ".gif", ".webp", ".bmp", ".tif", ".tiff",
      ".heic", ".heif", ".avif", ".crw", ".svg"
  };
  private static final String[] VIDEO_EXTENSIONS = {
      ".mp4", ".mov", ".m4v", ".mkv", ".avi", ".webm", ".3gp", ".wmv"
  };

  static boolean mediaName(String name) {
    if (name == null || name.isEmpty() || name.contains("/") || name.contains("\\")
        || name.getBytes(StandardCharsets.UTF_8).length > 160) return false;
    for (int offset = 0; offset < name.length();) {
      int value = name.codePointAt(offset);
      int type = Character.getType(value);
      if (type == Character.CONTROL || type == Character.FORMAT
          || type == Character.SURROGATE || type == Character.PRIVATE_USE
          || type == Character.UNASSIGNED || type == Character.LINE_SEPARATOR
          || type == Character.PARAGRAPH_SEPARATOR
          || (type == Character.SPACE_SEPARATOR && value != ' ')) return false;
      offset += Character.charCount(value);
    }
    String lower = name.toLowerCase(Locale.ROOT);
    for (String extension : EXTENSIONS) if (lower.endsWith(extension)) return true;
    for (String extension : VIDEO_EXTENSIONS) if (lower.endsWith(extension)) return true;
    return false;
  }

  static final class Item {
    final Uri uri;
    final String name, digest;
    final long size;
    final BooleanSupplier valid;
    final Consumer<Boolean> complete;

    Item(Uri uri, String name, String digest, long size,
        BooleanSupplier valid, Consumer<Boolean> complete) {
      this.uri = uri;
      this.name = name;
      this.digest = digest;
      this.size = size;
      this.valid = valid;
      this.complete = complete;
    }
  }

  static final class Result {
    int queued, existing, failed;
  }

  private static final class InvalidItem extends IOException {
    final Item item;
    InvalidItem(Item item) {
      this.item = item;
    }
  }

  static List<List<Item>> partition(List<Item> items, long rawTarget) {
    List<List<Item>> groups = new ArrayList<>();
    List<Item> group = new ArrayList<>();
    long bytes = 0;
    for (Item item : items) {
      long cost = item.size + 4096;
      if (!group.isEmpty() && (bytes + cost > rawTarget || group.size() >= MAX_BATCH_ITEMS)) {
        groups.add(group);
        group = new ArrayList<>();
        bytes = 0;
      }
      group.add(item);
      bytes += cost;
    }
    if (!group.isEmpty()) groups.add(group);
    return groups;
  }

  static Result upload(Context context, ArchiveApi api, String contributor, List<Item> items,
      BooleanSupplier allowed, ArchiveApi.TransferProgress progress) throws Exception {
    Result result = new Result();
    for (List<Item> group : partition(items, RAW_TARGET)) {
      uploadGroup(context, api, contributor, group, allowed, progress, result);
    }
    return result;
  }

  private static void uploadGroup(Context context, ArchiveApi api, String contributor,
      List<Item> original, BooleanSupplier allowed, ArchiveApi.TransferProgress progress,
      Result result) throws Exception {
    ArrayList<Item> items = new ArrayList<>(original);
    while (!items.isEmpty()) {
      if (!allowed.getAsBoolean()) throw new IOException("Upload cancelled");
      File archive = File.createTempFile("canalave-upload-", ".tgz", context.getCacheDir());
      try {
        String digest;
        try {
          digest = createArchive(context.getContentResolver(), archive, items, allowed);
        } catch (InvalidItem invalid) {
          items.remove(invalid.item);
          result.failed++;
          continue;
        }
        if (archive.length() > MAX_BYTES) {
          if (items.size() == 1) {
            result.failed++;
            return;
          }
          int middle = items.size() / 2;
          uploadGroup(context, api, contributor, items.subList(0, middle), allowed, progress, result);
          uploadGroup(context, api, contributor, items.subList(middle, items.size()), allowed, progress, result);
          return;
        }
        boolean queued = api.uploadArchive(archive, contributor, digest, allowed::getAsBoolean, progress);
        if (queued) result.queued += items.size();
        else result.existing += items.size();
        for (Item item : items) item.complete.accept(queued);
        return;
      } finally {
        archive.delete();
      }
    }
  }

  static String createArchive(ContentResolver resolver, File output, List<Item> items,
      BooleanSupplier allowed) throws Exception {
    MessageDigest archiveHash = MessageDigest.getInstance("SHA-256");
    try (DigestOutputStream digest = new DigestOutputStream(
            new BufferedOutputStream(new FileOutputStream(output)), archiveHash);
        GZIPOutputStream gzip = new GZIPOutputStream(digest, 65536);
        TarArchiveOutputStream tar = new TarArchiveOutputStream(gzip)) {
      tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
      tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
      tar.setAddPaxHeadersForNonAsciiNames(true);
      for (Item item : items) {
        if (!allowed.getAsBoolean()) throw new IOException("Upload cancelled");
        if (!item.valid.getAsBoolean() || item.size <= 0 || item.size > MAX_BYTES)
          throw new InvalidItem(item);
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        TarArchiveEntry entry = new TarArchiveEntry(item.name);
        entry.setSize(item.size);
        tar.putArchiveEntry(entry);
        try (InputStream input = resolver.openInputStream(item.uri)) {
          if (input == null) throw new InvalidItem(item);
          byte[] buffer = new byte[65536];
          int n;
          long size = 0;
          while ((n = input.read(buffer)) != -1) {
            if (!allowed.getAsBoolean()) throw new IOException("Upload cancelled");
            size += n;
            if (size > item.size) throw new InvalidItem(item);
            hash.update(buffer, 0, n);
            tar.write(buffer, 0, n);
          }
          if (size != item.size || !hex(hash.digest()).equals(item.digest)
              || !item.valid.getAsBoolean()) throw new InvalidItem(item);
        } catch (InvalidItem invalid) {
          throw invalid;
        } catch (IOException error) {
          if (!allowed.getAsBoolean()) throw error;
          throw new InvalidItem(item);
        }
        tar.closeArchiveEntry();
      }
      tar.finish();
    }
    return hex(archiveHash.digest());
  }

  static String hex(byte[] digest) {
    StringBuilder result = new StringBuilder();
    for (byte value : digest) result.append(String.format(Locale.ROOT, "%02x", value & 0xff));
    return result.toString();
  }
}
