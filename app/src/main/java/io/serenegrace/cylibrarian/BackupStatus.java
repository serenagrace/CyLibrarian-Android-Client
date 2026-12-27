package io.serenegrace.cylibrarian;

import android.content.Context;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.text.DateFormat;
import java.util.Date;

final class BackupStatus {
  private BackupStatus() {}

  static void update(Context context, Settings settings, TextView status,
      TextView scheduleStatus, ProgressBar progress) {
    boolean paused = settings.prefs.getBoolean("paused", true);
    String last = settings.prefs.getString("status", "No completed scan yet.");
    if (BackupJob.isScanning() && (!paused || BackupJob.isManualScanning())) {
      status.setText(settings.prefs.getString("progress", "Starting scan..."));
      int total = settings.prefs.getInt("progress_total", 0);
      progress.setVisibility(View.VISIBLE);
      progress.setIndeterminate(total == 0);
      if (total > 0) {
        progress.setMax(total);
        progress.setProgress(Math.max(0, settings.prefs.getInt("progress_current", 0) - 1));
      }
    } else {
      progress.setVisibility(View.GONE);
      status.setText((paused ? "Paused.\n" : "No scan running.\n") + last);
    }
    if (paused) {
      scheduleStatus.setText("Background scheduling: paused.");
    } else if (BackupJob.isScanning()) {
      scheduleStatus.setText("Background scheduling: scan running.");
    } else if (BackupJob.isScheduled(context)) {
      long earliest = settings.prefs.getLong("next_scan_time", 0);
      if (earliest == 0) {
        scheduleStatus.setText("Background scheduling: scheduled; start time unknown.");
      } else {
        String date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(new Date(earliest));
        scheduleStatus.setText(
            "Background scheduling: earliest " + date + ". Android may delay the scan.");
      }
    } else {
      scheduleStatus.setText("Background scheduling: no job scheduled.");
    }
  }
}
