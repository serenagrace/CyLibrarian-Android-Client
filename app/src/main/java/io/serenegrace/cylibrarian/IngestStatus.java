package io.serenegrace.cylibrarian;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

final class IngestStatus {
  private IngestStatus() {}

  static String duration(JSONObject data, String key) {
    if (data.isNull(key)) return "Unavailable";
    long seconds = Math.max(0, Math.round(data.optDouble(key, 0)));
    StringBuilder result = new StringBuilder();
    int[] units = {86400, 3600, 60, 1};
    String[] suffix = {"d", "h", "m", "s"};
    for (int i = 0; i < units.length; i++) {
      long value = seconds / units[i];
      if (value > 0) {
        if (result.length() > 0) result.append(' ');
        result.append(value).append(suffix[i]);
      }
      seconds %= units[i];
    }
    return result.length() == 0 ? "0s" : result.toString();
  }

  private static String timing(JSONObject data, String key, String emptyReason) {
    return data.has(key) && data.isNull(key) ? emptyReason : duration(data, key);
  }

  private static String remoteTiming(JSONObject data) {
    if (data.isNull("average_seconds") && data.optInt("untimed_files") > 0)
      return "No timing reported; update the worker";
    return timing(data, "average_seconds", "No timed completions this uptime");
  }

  static String size(JSONObject data, String key) {
    if (data.isNull(key)) return "Calculating or unavailable";
    double bytes = data.optDouble(key);
    String[] units = {"B", "KiB", "MiB", "GiB", "TiB", "PiB"};
    int unit = 0;
    while (bytes >= 1024 && unit < units.length - 1) {
      bytes /= 1024;
      unit++;
    }
    return String.format(Locale.ROOT, "%.1f %s", bytes, units[unit]);
  }

  private static String counts(JSONObject counts) {
    if (counts == null || counts.length() == 0) return "none";
    List<String> entries = new ArrayList<>();
    Iterator<String> keys = counts.keys();
    while (keys.hasNext()) {
      String key = keys.next();
      entries.add(key + ": " + counts.optString(key));
    }
    return String.join(", ", entries);
  }

  static String format(JSONObject data) {
    StringBuilder out = new StringBuilder();
    out.append("State: ").append(data.optString("state", "unknown"));
    out.append("\nConnected desktop workers: ").append(data.optInt("connected_workers", 0));
    out.append("\nInbox jobs: ").append(counts(data.optJSONObject("jobs")));
    out.append("\nSubmission jobs: ").append(counts(data.optJSONObject("submission_jobs")));
    out.append("\nDuplicate files discarded: ").append(data.optString("duplicate_files", "Unavailable"))
        .append(" (metadata retained)");
    out.append("\nFiles queued for analysis: ").append(data.optString("queued_files", "Unavailable"));
    out.append("\nFiles analyzed or skipped: ").append(data.optString("processed_files", "Unavailable"));
    out.append("\nArchived files (including Trash): ").append(data.optString("archived_files", "Unavailable"));
    out.append("\nCanalave disk usage: ").append(size(data, "disk_usage_bytes"));
    out.append("\nAnalysis queue ETA: ").append(timing(data, "analysis_eta_seconds",
        data.optString("analysis_eta_reason", "Unavailable")))
        .append(" (current queue only; excludes future imports)");
    out.append("\nActive ingest time since startup: ").append(duration(data, "active_seconds"));
    out.append("\nAverage analysis time: ").append(timing(data, "average_analysis_seconds", "No timed analysis samples"));
    out.append("\nAverage local processing time this uptime: ")
        .append(timing(data, "average_ingest_uptime_seconds", "No timed local completions this uptime"));
    JSONObject remote = data.optJSONObject("remote_worker_statistics");
    if (remote != null) {
      out.append("\nRemote analyses this uptime: ").append(remote.optInt("files_processed"))
          .append("; average time: ").append(remoteTiming(remote));
      JSONArray workers = remote.optJSONArray("workers");
      if (workers != null) for (int i = 0; i < workers.length(); i++) {
        JSONObject worker = workers.optJSONObject(i);
        if (worker == null) continue;
        String id = worker.optString("id");
        out.append("\nWorker ").append(id.substring(0, Math.min(8, id.length())))
            .append(": ").append(worker.optInt("files_processed"))
            .append(" files; average time: ").append(remoteTiming(worker));
      }
    }
    recent(out, data.optJSONArray("recent_jobs"), "Recent inbox jobs:", true);
    recent(out, data.optJSONArray("recent_submissions"), "Recent submission jobs:", false);
    return out.toString();
  }

  private static void recent(StringBuilder out, JSONArray jobs, String heading, boolean processed) {
    if (jobs == null || jobs.length() == 0) return;
    out.append('\n').append(heading);
    for (int i = 0; i < jobs.length(); i++) {
      JSONObject job = jobs.optJSONObject(i);
      if (job == null) continue;
      out.append('\n').append(job.optString("id")).append(' ').append(job.optString("name"))
          .append(": ").append(job.optString("status"));
      if (processed) out.append(" (").append(job.optInt("processed")).append(" entries)");
      if (!job.isNull("error") && !job.optString("error").isEmpty())
        out.append(": ").append(job.optString("error"));
    }
  }
}
