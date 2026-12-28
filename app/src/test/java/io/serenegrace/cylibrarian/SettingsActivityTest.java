package io.serenegrace.cylibrarian;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.graphics.drawable.ColorDrawable;
import android.graphics.Insets;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.TextView;
import java.time.Duration;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowToast;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SettingsActivityTest {
  private View find(View view, String text) {
    if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return view;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        View match = find(group.getChildAt(i), text);
        if (match != null) return match;
      }
    }
    return null;
  }

  private View findDescription(View view, String text) {
    if (text.contentEquals(view.getContentDescription() == null
        ? "" : view.getContentDescription())) return view;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        View match = findDescription(group.getChildAt(i), text);
        if (match != null) return match;
      }
    }
    return null;
  }

  @Test
  public void toolbarShowsOnlyBackAndKeepsSystemStatusBar() {
    ActivityController<SettingsActivity> controller = Robolectric.buildActivity(SettingsActivity.class).setup();
    try {
      SettingsActivity activity = controller.get();
      View back = findDescription(activity.findViewById(android.R.id.content), "Back to navigation");
      assertNotNull(back);
      assertEquals(1, ((ViewGroup) back.getParent()).getChildCount());
      assertEquals(((ColorDrawable) ((View) back.getParent()).getBackground()).getColor(),
          activity.getWindow().getStatusBarColor());
      assertEquals(0, activity.getWindow().getDecorView().getSystemUiVisibility()
          & View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
      assertEquals(0, activity.getWindow().getAttributes().flags
          & android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
      back.performClick();
      assertTrue(activity.isFinishing());
    } finally {
      controller.pause().stop().destroy();
    }
  }

  @Test
  @Config(sdk = 35)
  public void settingsDrawsToolbarColorBehindStatusBar() {
    ActivityController<SettingsActivity> controller = Robolectric.buildActivity(SettingsActivity.class).setup();
    try {
      SettingsActivity activity = controller.get();
      ViewGroup content = activity.findViewById(android.R.id.content);
      ViewGroup root = (ViewGroup) content.getChildAt(0);
      View statusBackground = root.getChildAt(0);
      root.getChildAt(1).dispatchApplyWindowInsets(new WindowInsets.Builder()
          .setSystemWindowInsets(Insets.of(0, 40, 0, 24)).build());
      assertEquals(40, statusBackground.getLayoutParams().height);
      assertEquals(Appearance.toolbarColor(activity),
          ((ColorDrawable) statusBackground.getBackground()).getColor());
    } finally {
      controller.pause().stop().destroy();
    }
  }

  @Test
  public void wireguardLinkOpensOfficialGooglePlayListing() {
    ActivityController<SettingsActivity> controller = Robolectric.buildActivity(SettingsActivity.class).setup();
    try {
      SettingsActivity activity = controller.get();
      find(activity.findViewById(android.R.id.content), "Get WireGuard on Google Play").performClick();
      Intent intent = shadowOf(activity).getNextStartedActivity();
      assertEquals(Intent.ACTION_VIEW, intent.getAction());
      assertEquals("https://play.google.com/store/apps/details?id=com.wireguard.android",
          intent.getDataString());
    } finally {
      controller.pause().stop().destroy();
    }
  }

  @Test
  public void appearanceAndAccentChoicesAreIndependent() {
    Settings settings = new Settings(RuntimeEnvironment.getApplication());
    settings.prefs.edit().clear().putString("theme", "dark").commit();
    ActivityController<SettingsActivity> controller = Robolectric.buildActivity(SettingsActivity.class).setup();
    try {
      View root = controller.get().findViewById(android.R.id.content);
      find(root, "Accent colors: Canalave").performClick();
      android.app.AlertDialog dialog = (android.app.AlertDialog) ShadowAlertDialog.getLatestAlertDialog();
      dialog.getListView().performItemClick(dialog.getListView().getChildAt(1), 1, 1);
      assertTrue("system".equals(settings.prefs.getString("accent", "")));
      assertTrue("dark".equals(settings.prefs.getString("theme", "")));
      find(root, "Appearance: dark").performClick();
      dialog = (android.app.AlertDialog) ShadowAlertDialog.getLatestAlertDialog();
      dialog.getListView().performItemClick(dialog.getListView().getChildAt(0), 0, 0);
      assertTrue("system".equals(settings.prefs.getString("theme", "")));
      assertTrue("system".equals(settings.prefs.getString("accent", "")));
    } finally {
      controller.pause().stop().destroy();
      settings.prefs.edit().clear().commit();
    }
  }

  @Test
  public void rapidVersionTapsUnlockAndPersistNsfwControl() throws Exception {
    Settings settings = new Settings(RuntimeEnvironment.getApplication());
    settings.prefs.edit().clear().putBoolean("include_nsfw", true).commit();
    ActivityController<SettingsActivity> controller = Robolectric.buildActivity(SettingsActivity.class).setup();
    SettingsActivity activity = controller.get();
    ArchiveSession session = new ArchiveSession(activity);
    try {
      View root = activity.findViewById(android.R.id.content);
      String versionName = activity.getPackageManager()
          .getPackageInfo(activity.getPackageName(), 0).versionName;
      View version = find(root, "Version " + versionName);
      assertNotNull(version);
      assertTrue(version instanceof Button);
      ViewGroup layout = (ViewGroup) version.getParent();
      int versionPosition = layout.indexOfChild(version);
      assertTrue(layout.indexOfChild(find(root, "Check for updates"))
          < versionPosition);
      assertTrue(layout.indexOfChild(find(root, "Download and install CA certificate"))
          < versionPosition);
      assertTrue(layout.indexOfChild(find(root, "Get WireGuard on Google Play"))
          < versionPosition);
      assertTrue(layout.indexOfChild(find(root, "Scan now"))
          < layout.indexOfChild(find(root, "Check for updates")));
      assertNull(find(root, "Include NSFW items: On"));
      assertNull(find(root, "Include NSFW items: Off"));
      assertFalse(session.nsfw());
      ShadowToast.reset();
      for (int i = 0; i < 9; i++) version.performClick();
      assertFalse(settings.prefs.getBoolean("developer_mode", false));
      ShadowSystemClock.advanceBy(Duration.ofMillis(1001));
      for (int i = 0; i < 9; i++) version.performClick();
      assertNull(find(root, "Include NSFW items: On"));
      version.performClick();
      assertNull(ShadowToast.getTextOfLatestToast());
      Button control = (Button) find(root, "Include NSFW items: On");
      assertNotNull(control);
      assertTrue(layout.indexOfChild((View) control.getParent())
          > layout.indexOfChild(find(root, "Accent colors: Canalave")));
      assertTrue(layout.indexOfChild((View) control.getParent())
          < layout.indexOfChild(find(root, "Scan now")));
      assertTrue(session.nsfw());
      control.performClick();
      assertFalse(session.nsfw());
      assertNotNull(find(root, "Include NSFW items: Off"));
      version.performClick();
      controller.pause().stop().destroy();
      controller = Robolectric.buildActivity(SettingsActivity.class).setup();
      root = controller.get().findViewById(android.R.id.content);
      control = (Button) find(root, "Include NSFW items: Off");
      assertNotNull(control);
      control.performClick();
      assertTrue(session.nsfw());
    } finally {
      session.close();
      controller.pause().stop().destroy();
      settings.prefs.edit().clear().commit();
    }
  }

  @Test
  public void scanNowButtonSchedulesManualScanWhilePaused() {
    Settings settings = new Settings(RuntimeEnvironment.getApplication());
    settings.prefs.edit().clear().putBoolean("paused", true).commit();
    BackupJob.cancel(RuntimeEnvironment.getApplication());
    ActivityController<SettingsActivity> controller = Robolectric.buildActivity(SettingsActivity.class).setup();
    try {
      find(controller.get().findViewById(android.R.id.content), "Scan now").performClick();
      assertNotNull(controller.get().getSystemService(android.app.job.JobScheduler.class)
          .getPendingJob(BackupJob.MANUAL_JOB_ID));
      assertTrue(settings.prefs.getBoolean("paused", false));
    } finally {
      BackupJob.cancel(RuntimeEnvironment.getApplication());
      controller.pause().stop().destroy();
      settings.prefs.edit().clear().commit();
    }
  }
}
