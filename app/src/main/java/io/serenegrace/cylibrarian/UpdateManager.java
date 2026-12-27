package io.serenegrace.cylibrarian;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;

final class UpdateManager {
  private static final String RELEASES =
      "https://api.github.com/repos/serenagrace/CyLibrarian-Android-Client/releases/latest";
  private static final String DOWNLOAD_PREFIX =
      "https://github.com/serenagrace/CyLibrarian-Android-Client/releases/download/";
  private final Activity activity;
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final OkHttpClient client = new OkHttpClient();
  private volatile boolean closed;
  private File pending;

  UpdateManager(Activity activity) {
    this.activity = activity;
  }

  void check() {
    toast("Checking for updates...");
    executor.execute(() -> {
      try {
        JSONObject release;
        try (Response response = client.newCall(new Request.Builder().url(RELEASES).build()).execute()) {
          if (!response.isSuccessful() || response.body() == null)
            throw new IOException("Could not check the latest release.");
          try (InputStream input = response.body().byteStream();
               ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
              if (output.size() + count > 1024 * 1024) throw new IOException("Release metadata too large.");
              output.write(buffer, 0, count);
            }
            release = new JSONObject(output.toString("UTF-8"));
          }
        }
        String version = release.getString("tag_name");
        String current = activity.getPackageManager()
            .getPackageInfo(activity.getPackageName(), 0).versionName;
        int comparison = compareVersions(version, current);
        JSONArray assets = release.getJSONArray("assets");
        String url = null;
        for (int i = 0; i < assets.length(); i++) {
          JSONObject asset = assets.getJSONObject(i);
          String name = asset.optString("name");
          String candidate = asset.optString("browser_download_url");
          if (name.endsWith(".apk") && candidate.startsWith(DOWNLOAD_PREFIX)) {
            if (url != null) throw new IOException("Release has multiple APKs; install from GitHub instead.");
            url = candidate;
          }
        }
        String download = url;
        onMain(() -> {
          if (comparison <= 0) toast("You have the latest release (" + current + ").");
          else if (download == null) toast("The latest release has no installable APK.");
          else new AlertDialog.Builder(activity).setTitle("Update available")
              .setMessage("Download and install " + version + "? Android will ask for confirmation.")
              .setNegativeButton("Cancel", null)
              .setPositiveButton("Download", (dialog, which) -> download(download, version))
              .show();
        });
      } catch (Exception error) {
        onMain(() -> toast(error.getMessage() == null ? "Update check failed." : error.getMessage()));
      }
    });
  }

  static int compareVersions(String first, String second) throws IOException {
    String[] a = first.replaceFirst("^v", "").split("\\.");
    String[] b = second.replaceFirst("^v", "").split("\\.");
    if (a.length != 3 || b.length != 3) throw new IOException("Unrecognized release version.");
    try {
      for (int i = 0; i < 3; i++) {
        if (!a[i].matches("[0-9]{1,9}") || !b[i].matches("[0-9]{1,9}"))
          throw new NumberFormatException();
        int compared = Integer.compare(Integer.parseInt(a[i]), Integer.parseInt(b[i]));
        if (compared != 0) return compared;
      }
      return 0;
    } catch (NumberFormatException error) {
      throw new IOException("Unrecognized release version.");
    }
  }

  private void download(String url, String version) {
    toast("Downloading update...");
    executor.execute(() -> {
      File file = new File(activity.getCacheDir(), UUID.randomUUID() + ".apk");
      try {
        try (Response response = client.newCall(new Request.Builder().url(url).build()).execute()) {
          if (!response.isSuccessful() || response.body() == null)
            throw new IOException("Could not download update.");
          try (InputStream input = response.body().byteStream();
               FileOutputStream output = new FileOutputStream(file)) {
            byte[] buffer = new byte[65536];
            long total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
              total += count;
              if (total > 256L * 1024 * 1024) throw new IOException("Update is too large.");
              output.write(buffer, 0, count);
            }
          }
        }
        verify(file, version);
        onMain(() -> {
          pending = file;
          if (!activity.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(activity).setTitle("Allow app updates")
                .setMessage("Allow this app to install updates, then return to finish installation.")
                .setNegativeButton("Cancel", (d, w) -> pending = null)
                .setPositiveButton("Open settings", (d, w) ->
                    activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()))))
                .show();
          } else resumePending();
        });
      } catch (Exception error) {
        file.delete();
        onMain(() -> toast(error.getMessage() == null ? "Update download failed." : error.getMessage()));
      }
    });
  }

  private void verify(File file, String version) throws Exception {
    PackageManager manager = activity.getPackageManager();
    int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES
        : PackageManager.GET_SIGNATURES;
    PackageInfo installed = manager.getPackageInfo(activity.getPackageName(), flags);
    PackageInfo update = manager.getPackageArchiveInfo(file.getAbsolutePath(), flags);
    if (update == null || !activity.getPackageName().equals(update.packageName)
        || !version.replaceFirst("^v", "").equals(update.versionName))
      throw new IOException("The APK does not match this app and release.");
    long installedCode = Build.VERSION.SDK_INT >= 28 ? installed.getLongVersionCode() : installed.versionCode;
    long updateCode = Build.VERSION.SDK_INT >= 28 ? update.getLongVersionCode() : update.versionCode;
    if (updateCode <= installedCode) throw new IOException("The APK is not newer than the installed app.");
    Signature[] currentSigners = signatures(installed);
    Signature[] newSigners = signatures(update);
    if (currentSigners == null || newSigners == null
        || currentSigners.length != newSigners.length
        || !Arrays.asList(currentSigners).containsAll(Arrays.asList(newSigners)))
      throw new IOException("The update uses a different signing key and cannot preserve this installation.");
  }

  private Signature[] signatures(PackageInfo info) {
    if (Build.VERSION.SDK_INT >= 28)
      return info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
    return info.signatures;
  }

  void resumePending() {
    if (pending == null || !activity.getPackageManager().canRequestPackageInstalls()) return;
    Uri uri = Uri.parse("content://" + activity.getPackageName() + ".shared/" + pending.getName());
    Intent install = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    pending = null;
    activity.startActivity(install);
  }

  private void onMain(Runnable action) {
    activity.runOnUiThread(() -> {
      if (!closed && !activity.isFinishing() && !activity.isDestroyed()) action.run();
    });
  }

  private void toast(String message) {
    Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
  }

  void close() {
    closed = true;
    executor.shutdownNow();
  }
}
