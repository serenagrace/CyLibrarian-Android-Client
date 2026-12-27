package io.serenegrace.cylibrarian;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.res.ColorStateList;
import android.content.SharedPreferences;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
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

public final class SettingsActivity extends Activity {
  private Settings settings;
  private EditText server, contributor, delay, scanInterval, password;
  private CheckBox paused, bypass;
  private LinearLayout albumList;
  private TextView status;
  private TextView scheduleStatus;
  private ProgressBar progress;
  private Set<String> selected;
  private int albumRequest;
  private UpdateManager updates;
  private CertificateDownload certificates;
  private int versionTaps;
  private long lastVersionTap;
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
    String theme = new Settings(this).prefs.getString("theme", "system");
    if ("light".equals(theme)) setTheme(android.R.style.Theme_Material_Light_NoActionBar);
    else if ("dark".equals(theme)) setTheme(android.R.style.Theme_Material_NoActionBar);
    else if ((getResources().getConfiguration().uiMode
        & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
        == android.content.res.Configuration.UI_MODE_NIGHT_YES)
      setTheme(android.R.style.Theme_Material_NoActionBar);
    else setTheme(android.R.style.Theme_Material_Light_NoActionBar);
    Appearance.applyAccent(this);
    super.onCreate(state);
    settings = new Settings(this);
    updates = new UpdateManager(this);
    certificates = new CertificateDownload(this);
    selected = new HashSet<>(settings.prefs.getStringSet("albums", Collections.emptySet()));
    LinearLayout shell = new LinearLayout(this);
    shell.setOrientation(LinearLayout.VERTICAL);
    shell.setOnApplyWindowInsetsListener(
        (view, insets) -> {
          view.setPadding(
              insets.getSystemWindowInsetLeft(),
              insets.getSystemWindowInsetTop(),
              insets.getSystemWindowInsetRight(),
              insets.getSystemWindowInsetBottom());
          return insets;
        });
    LinearLayout toolbar = new LinearLayout(this);
    toolbar.setBackgroundColor(Appearance.toolbarColor(this));
    ImageButton back = new ImageButton(this);
    back.setImageResource(R.drawable.ic_back);
    back.setImageTintList(ColorStateList.valueOf(Color.WHITE));
    back.setScaleType(ImageView.ScaleType.CENTER);
    back.setBackgroundColor(Color.TRANSPARENT);
    back.setContentDescription("Back to navigation");
    back.setOnClickListener(v -> {
      if (isTaskRoot()) {
        startActivity(new Intent(this, MainActivity.class).putExtra("show_navigation", true));
      }
      finish();
    });
    int density = (int) (getResources().getDisplayMetrics().density * 48 + 0.5f);
    toolbar.addView(back, new LinearLayout.LayoutParams(density, density));
    int toolbarHeight = (int) (getResources().getDisplayMetrics().density * 56 + 0.5f);
    shell.addView(toolbar, new LinearLayout.LayoutParams(-1, toolbarHeight));
    ScrollView scroll = new ScrollView(this);
    scroll.setClipToPadding(false);
    shell.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout layout = new LinearLayout(this);
    layout.setOrientation(LinearLayout.VERTICAL);
    int padding = (int) (16 * getResources().getDisplayMetrics().density);
    layout.setPadding(padding, padding, padding, padding);
    scroll.addView(layout);
    setContentView(shell);
    label(layout, "App");
    Button appearance = new Button(this);
    appearance.setText("Appearance: " + ("system".equals(theme) ? "Match system" : theme));
    appearance.setOnClickListener(v -> {
      String[] choices = {"system", "light", "dark"};
      new android.app.AlertDialog.Builder(this).setTitle("Appearance")
          .setItems(new String[] {"Match system", "Light", "Dark"}, (dialog, choice) -> {
            settings.prefs.edit().putString("theme", choices[choice]).apply();
            appearance.setText("Appearance: " + (choice == 0 ? "Match system" : choices[choice]));
            Toast.makeText(this, "Appearance applies when you leave Settings.", Toast.LENGTH_SHORT).show();
          }).show();
    });
    layout.addView(appearance);
    Button accent = new Button(this);
    accent.setText("Accent colors: "
        + ("system".equals(settings.prefs.getString("accent", "canalave")) ? "System" : "Canalave"));
    accent.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
        .setTitle("Accent colors")
        .setItems(new String[] {"Canalave", "System"}, (dialog, choice) -> {
          settings.prefs.edit().putString("accent", choice == 0 ? "canalave" : "system").apply();
          accent.setText("Accent colors: " + (choice == 0 ? "Canalave" : "System"));
          Toast.makeText(this, "Accent colors apply when you leave Settings.", Toast.LENGTH_SHORT).show();
        }).show());
    layout.addView(accent);
    LinearLayout developerOptions = new LinearLayout(this);
    developerOptions.setOrientation(LinearLayout.VERTICAL);
    layout.addView(developerOptions);
    if (settings.prefs.getBoolean("developer_mode", false)) showDeveloperOptions(developerOptions);
    label(layout, "Backup progress");
    status = label(layout, "");
    scheduleStatus = label(layout, "");
    progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
    layout.addView(
        progress,
        new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    Button scanNow = new Button(this);
    scanNow.setText("Scan now");
    scanNow.setOnClickListener(v -> Toast.makeText(this,
        BackupJob.scanNow(this)
            ? "Scan requested using saved settings."
            : "A scan is running or Android could not schedule it.",
        Toast.LENGTH_SHORT).show());
    layout.addView(scanNow);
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
    label(layout, "Background backup check interval (hours, minimum 6)");
    scanInterval = input(layout, Long.toString(settings.prefs.getLong(
        "scan_interval_hours", BackupPolicy.MIN_SCAN_HOURS)), InputType.TYPE_CLASS_NUMBER);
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
    Button notifications = new Button(this);
    notifications.setText("Backup notification settings");
    notifications.setOnClickListener(v -> startActivity(
        new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName())));
    layout.addView(notifications);
    label(layout, "Albums to back up");
    albumList = new LinearLayout(this);
    albumList.setOrientation(LinearLayout.VERTICAL);
    layout.addView(albumList);
    Button save = new Button(this);
    save.setText(R.string.save_settings);
    save.setOnClickListener(v -> save());
    layout.addView(save);
    label(layout, "App information");
    Button checkUpdates = new Button(this);
    checkUpdates.setText("Check for updates");
    checkUpdates.setOnClickListener(v -> updates.check());
    layout.addView(checkUpdates);
    Button certificate = new Button(this);
    certificate.setText("Download and install CA certificate");
    certificate.setOnClickListener(v ->
        certificates.start(settings.prefs.getString("origin", "")));
    layout.addView(certificate);
    Button wireguard = new Button(this);
    wireguard.setText("Get WireGuard on Google Play");
    wireguard.setOnClickListener(v -> {
      try {
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(
            "https://play.google.com/store/apps/details?id=com.wireguard.android")));
      } catch (ActivityNotFoundException error) {
        Toast.makeText(this, "No app can open the Google Play link.", Toast.LENGTH_SHORT).show();
      }
    });
    layout.addView(wireguard);
    String appVersion;
    try {
      appVersion = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
    } catch (android.content.pm.PackageManager.NameNotFoundException error) {
      appVersion = "unknown";
    }
    Button version = new Button(this);
    version.setText("Version " + appVersion);
    layout.addView(version);
    version.setOnClickListener(v -> {
      if (settings.prefs.getBoolean("developer_mode", false)) return;
      long now = SystemClock.elapsedRealtime();
      if (versionTaps > 0 && now - lastVersionTap > 1000) versionTaps = 0;
      lastVersionTap = now;
      if (++versionTaps == 10) {
        settings.prefs.edit().putBoolean("developer_mode", true).apply();
        showDeveloperOptions(developerOptions);
      }
    });
  }

  @Override
  public void onResume() {
    super.onResume();
    settings.prefs.registerOnSharedPreferenceChangeListener(statusListener);
    updateStatus();
    if (albumList != null) albums();
    if (updates != null) updates.resumePending();
  }

  @Override
  public void onPause() {
    settings.prefs.unregisterOnSharedPreferenceChangeListener(statusListener);
    super.onPause();
  }

  @Override
  public void onDestroy() {
    if (updates != null) updates.close();
    if (certificates != null) certificates.close();
    super.onDestroy();
  }

  private void updateStatus() {
    if (status == null) return;
    boolean isPaused = settings.prefs.getBoolean("paused", true);
    String last = settings.prefs.getString("status", "No completed scan yet.");
    if (BackupJob.isScanning() && (!isPaused || BackupJob.isManualScanning())) {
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

  private void showDeveloperOptions(LinearLayout parent) {
    Button nsfw = new Button(this);
    nsfw.setText("Include NSFW items: "
        + (settings.prefs.getBoolean("include_nsfw", false) ? "On" : "Off"));
    nsfw.setOnClickListener(v -> {
      boolean enabled = !settings.prefs.getBoolean("include_nsfw", false);
      settings.prefs.edit().putBoolean("include_nsfw", enabled).apply();
      nsfw.setText("Include NSFW items: " + (enabled ? "On" : "Off"));
    });
    parent.addView(nsfw);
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
      long hours = Long.parseLong(scanInterval.getText().toString());
      if (hours < BackupPolicy.MIN_SCAN_HOURS || hours > BackupPolicy.MAX_SCAN_HOURS)
        throw new IllegalArgumentException("Check interval must be between 6 and 8760 hours.");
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
          .putLong("scan_interval_hours", hours)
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
      if (!paused.isChecked() && Build.VERSION.SDK_INT >= 33
          && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
              != android.content.pm.PackageManager.PERMISSION_GRANTED)
        requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 2);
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
