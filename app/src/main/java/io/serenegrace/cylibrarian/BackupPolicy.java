package io.serenegrace.cylibrarian;

final class BackupPolicy {
  static final long HOUR = 60 * 60 * 1000L;
  static final long MIN_SCAN_HOURS = 6;
  static final long MAX_SCAN_HOURS = 8760;
  static final long SCAN_INTERVAL = MIN_SCAN_HOURS * HOUR;
  static final long RECHECK_INTERVAL = 24 * 60 * 60 * 1000L;

  static long scanInterval(Settings settings) {
    long hours = settings.prefs.getLong("scan_interval_hours", MIN_SCAN_HOURS);
    return Math.max(MIN_SCAN_HOURS, Math.min(MAX_SCAN_HOURS, hours)) * HOUR;
  }

  static long remaining(long lastStart, long now, long interval) {
    if (lastStart <= 0) return 0;
    return Math.max(0, interval - Math.max(0, now - lastStart));
  }

  static long due(long firstSeen, long delayMinutes, long checked) {
    long due = firstSeen + delayMinutes * 60_000L;
    return checked == 0 ? due : Math.max(due, checked + RECHECK_INTERVAL);
  }
}
