package io.serenegrace.cylibrarian;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class UploadProgress {
  private static final Map<String, long[]> active = new HashMap<>();

  static synchronized String begin(long total) {
    String id = UUID.randomUUID().toString();
    active.put(id, new long[] {0, total});
    return id;
  }

  static synchronized void update(String id, long sent) {
    long[] entry = active.get(id);
    if (entry != null) entry[0] = Math.min(entry[1], Math.max(0, sent));
  }

  static synchronized void finish(String id) {
    active.remove(id);
  }

  static synchronized long[] snapshot() {
    long sent = 0, total = 0;
    for (long[] entry : active.values()) {
      sent += entry[0];
      total += entry[1];
    }
    return new long[] {sent, total, active.size()};
  }
}
