package io.serenegrace.cylibrarian;

final class BackupPolicy {
  static final long SCAN_INTERVAL = 15 * 60 * 1000L;
  static final long RECHECK_INTERVAL = 24 * 60 * 60 * 1000L;

  static long due(long firstSeen, long delayMinutes, long checked) {
    long due = firstSeen + delayMinutes * 60_000L;
    return checked == 0 ? due : Math.max(due, checked + RECHECK_INTERVAL);
  }
}
