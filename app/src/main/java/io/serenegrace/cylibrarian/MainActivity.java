package io.serenegrace.cylibrarian;

import android.Manifest;
import android.app.Activity;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.net.URI;
import java.net.URISyntaxException;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class MainActivity extends Activity {
  private Settings settings;
  private EditText server, contributor, delay, password;
  private CheckBox paused, bypass;
  private LinearLayout albumList;
  private TextView status;
  private TextView scheduleStatus;
  private ProgressBar progress;
  private Set<String> selected;
  private int albumRequest;
  private final SharedPreferences.OnSharedPreferenceChangeListener statusListener =
      (preferences, key) -> {
        if (key.equals("status")
            || key.equals("progress")
            || key.equals("progress_current")
            || key.equals("progress_total")
            || key.equals("progress_update")
            || key.equals("next_scan_time")
            || key.equals("paused")) updateStatus();
      };

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    settings = new Settings(this);
    selected = new HashSet<>(settings.prefs.getStringSet("albums", Collections.emptySet()));
    ScrollView scroll = new ScrollView(this);
    scroll.setClipToPadding(false);
    scroll.setOnApplyWindowInsetsListener(
        (view, insets) -> {
          view.setPadding(
              insets.getSystemWindowInsetLeft(),
              insets.getSystemWindowInsetTop(),
              insets.getSystemWindowInsetRight(),
              insets.getSystemWindowInsetBottom());
          return insets;
        });
    LinearLayout layout = new LinearLayout(this);
    layout.setOrientation(LinearLayout.VERTICAL);
    int padding = (int) (16 * getResources().getDisplayMetrics().density);
    layout.setPadding(padding, padding, padding, padding);
    scroll.addView(layout);
    setContentView(scroll);
    label(layout, "Backup progress");
    status = label(layout, "");
    scheduleStatus = label(layout, "");
    progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
    layout.addView(
        progress,
        new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    label(layout, "Canalave HTTPS address (IP or host, with optional port)");
    server =
        input(
            layout,
            settings.prefs.getString("origin", ""),
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
    label(layout, "Contributor");
    contributor =
        input(layout, settings.prefs.getString("contributor", ""), InputType.TYPE_CLASS_TEXT);
    label(layout, "Delay after discovery (minutes)");
    delay =
        input(
            layout,
            Long.toString(settings.prefs.getLong("delay", 10)),
            InputType.TYPE_CLASS_NUMBER);
    label(layout, "Portal password (leave blank to keep existing password)");
    password =
        input(layout, "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    bypass =
        checkbox(
            layout, "Portal uses password-free login", settings.prefs.getBoolean("bypass", false));
    paused = checkbox(layout, "Pause automatic uploads", settings.prefs.getBoolean("paused", true));
    Button permissions = new Button(this);
    permissions.setText(R.string.allow_photo_access);
    permissions.setOnClickListener(v -> requestPhotoAccess());
    layout.addView(permissions);
    label(layout, "Albums to back up");
    albumList = new LinearLayout(this);
    albumList.setOrientation(LinearLayout.VERTICAL);
    layout.addView(albumList);
    Button save = new Button(this);
    save.setText(R.string.save_settings);
    save.setOnClickListener(v -> save());
    layout.addView(save);
  }

  @Override
  public void onResume() {
    super.onResume();
    settings.prefs.registerOnSharedPreferenceChangeListener(statusListener);
    updateStatus();
    if (albumList != null) albums();
  }

  @Override
  public void onPause() {
    settings.prefs.unregisterOnSharedPreferenceChangeListener(statusListener);
    super.onPause();
  }

  private void updateStatus() {
    if (status == null) return;
    boolean isPaused = settings.prefs.getBoolean("paused", true);
    String last = settings.prefs.getString("status", "No completed scan yet.");
    if (!isPaused && BackupJob.isScanning()) {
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
      status.setText((isPaused ? "Paused.\n" : "No scan running.\n") + last);
    }
    if (isPaused) {
      scheduleStatus.setText("Background scheduling: paused.");
    } else if (BackupJob.isScanning()) {
      scheduleStatus.setText("Background scheduling: scan running.");
    } else if (BackupJob.isScheduled(this)) {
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

  private TextView label(LinearLayout parent, String text) {
    TextView view = new TextView(this);
    view.setText(text);
    parent.addView(view);
    return view;
  }

  private EditText input(LinearLayout parent, String value, int type) {
    EditText view = new EditText(this);
    view.setSingleLine(true);
    view.setInputType(type);
    view.setText(value);
    parent.addView(
        view,
        new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    return view;
  }

  private CheckBox checkbox(LinearLayout parent, String title, boolean value) {
    CheckBox view = new CheckBox(this);
    view.setText(title);
    view.setChecked(value);
    parent.addView(view);
    return view;
  }

  private void requestPhotoAccess() {
    if (Build.VERSION.SDK_INT >= 34) {
      requestPermissions(
          new String[] {
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
          },
          1);
    } else {
      requestPermissions(
          new String[] {
            Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_IMAGES
                : Manifest.permission.READ_EXTERNAL_STORAGE
          },
          1);
    }
  }

  @Override
  public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(requestCode, permissions, results);
    if (requestCode == 1) albums();
  }

  private void albums() {
    int request = ++albumRequest;
    albumList.removeAllViews();
    if (!BackupJob.hasAccess(this)) {
      label(
          albumList, "Allow access to all photos to select albums and back up in the background.");
      return;
    }
    label(albumList, "Loading albums...");
    new Thread(
            () -> {
              Map<String, String> albums = new LinkedHashMap<>();
              boolean failed = false;
              String[] columns = {
                MediaStore.Images.Media.BUCKET_ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME
              };
              try {
                ArrayList<Gallery.Volume> volumes = Gallery.volumes(this);
                for (Gallery.Volume volume : volumes) {
                  try (Cursor cursor =
                      getContentResolver()
                          .query(
                              volume.images,
                              columns,
                              null,
                              null,
                              MediaStore.Images.Media.BUCKET_DISPLAY_NAME + " ASC")) {
                    if (cursor == null) throw new IllegalStateException();
                    while (cursor.moveToNext()) {
                      String rawId = cursor.getString(0);
                      String name = cursor.getString(1);
                      if (rawId == null) continue;
                      String title = name == null ? "Unnamed album" : name;
                      if (volumes.size() > 1) title += " (" + volume.name + ")";
                      albums.put(volume.bucket(rawId), title);
                    }
                  }
                }
              } catch (RuntimeException error) {
                failed = true;
              }
              boolean loadFailed = failed;
              runOnUiThread(
                  () -> {
                    if (isFinishing() || isDestroyed() || request != albumRequest) return;
                    albumList.removeAllViews();
                    if (loadFailed) {
                      label(albumList, "Could not read albums. Check photo permissions.");
                    } else if (albums.isEmpty()) {
                      label(albumList, "No photo albums found.");
                    } else {
                      for (Map.Entry<String, String> album : albums.entrySet()) {
                        String id = album.getKey();
                        CheckBox box = checkbox(albumList, album.getValue(), selected.contains(id));
                        box.setOnCheckedChangeListener(
                            (button, checked) -> {
                              if (checked) selected.add(id);
                              else selected.remove(id);
                            });
                      }
                    }
                  });
            })
        .start();
  }

  private void save() {
    try {
      String address = server.getText().toString().trim();
      if (address.isEmpty()) throw new IllegalArgumentException("Enter a valid HTTPS address.");
      if (!address.contains("://")) address = "https://" + address;
      URI uri;
      try {
        uri = new URI(address);
      } catch (URISyntaxException error) {
        throw new IllegalArgumentException("Enter a valid HTTPS address.");
      }
      if (!"https".equalsIgnoreCase(uri.getScheme())
          || uri.getHost() == null
          || uri.getRawUserInfo() != null
          || (uri.getPath() != null && !uri.getPath().isEmpty() && !uri.getPath().equals("/"))
          || uri.getQuery() != null
          || uri.getFragment() != null
          || uri.getPort() > 65535)
        throw new IllegalArgumentException("Enter a valid HTTPS address.");
      String origin = "https://" + uri.getRawAuthority().toLowerCase(Locale.ROOT);
      String name = contributor.getText().toString().trim();
      if (name.isEmpty() || name.length() > 100)
        throw new IllegalArgumentException("Enter a contributor name of at most 100 characters.");
      long minutes = Long.parseLong(delay.getText().toString());
      if (minutes < 0 || minutes > 10080)
        throw new IllegalArgumentException("Delay must be between 0 and 10080 minutes.");
      if (bypass.isChecked()) settings.savePassword("");
      else if (password.length() > 0) settings.savePassword(password.getText().toString());
      boolean serverChanged = !origin.equals(settings.prefs.getString("origin", ""));
      boolean contributorChanged = !name.equals(settings.prefs.getString("contributor", ""));
      settings
          .prefs
          .edit()
          .putString("origin", origin)
          .putString("contributor", name)
          .putLong("delay", minutes)
          .putStringSet("albums", new HashSet<>(selected))
          .putBoolean("paused", paused.isChecked())
          .putBoolean("bypass", bypass.isChecked())
          .putLong("revision", settings.prefs.getLong("revision", 0) + 1)
          .apply();
      password.setText("");
      BackupJob.cancel(this);
      if (serverChanged || contributorChanged) {
        try (PhotoDatabase database = new PhotoDatabase(this)) {
          database.clearChecks();
        }
      }
      if (!paused.isChecked()) BackupJob.schedule(this, 0);
      Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show();
    } catch (Exception error) {
      String message =
          error instanceof IllegalArgumentException
              ? error.getMessage()
              : "Could not save settings.";
      Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
  }
}
