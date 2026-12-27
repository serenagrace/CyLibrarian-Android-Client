package io.serenegrace.cylibrarian;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.view.ViewGroup;
import android.os.Bundle;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowAlertDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class MainActivityTest {
  private View find(View view, String text, boolean description) {
    CharSequence value = description ? view.getContentDescription()
        : view instanceof TextView ? ((TextView) view).getText() : null;
    if (text.contentEquals(value == null ? "" : value)) return view;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        View match = find(group.getChildAt(i), text, description);
        if (match != null) return match;
      }
    }
    return null;
  }

  @Test
  public void toolbarUsesCenteredWhiteIconsOnSolidBackground() {
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    View root = activity.findViewById(android.R.id.content);
    for (String description : new String[] {"Open navigation", "Filter", "Search", "Upload photos"}) {
      ImageButton button = (ImageButton) find(root, description, true);
      assertNotNull(button);
      assertEquals(ImageView.ScaleType.CENTER, button.getScaleType());
      assertEquals(Color.WHITE, button.getImageTintList().getDefaultColor());
      assertEquals(Color.TRANSPARENT, ((ColorDrawable) button.getBackground()).getColor());
      assertEquals(Color.rgb(29, 44, 64),
          ((ColorDrawable) ((View) button.getParent()).getBackground()).getColor());
    }
    assertNotNull(find(root, "Canalave", false));
    activity.showPage("Text / Browse");
    assertNotNull(find(root, "Canalave", false));
    assertEquals(View.GONE, find(root, "Upload photos", true).getVisibility());
    activity.showPage("Photos / Archive");
    assertEquals(View.GONE, find(root, "Upload photos", true).getVisibility());
    activity.showPage("Review / Pending");
    assertEquals(View.GONE, find(root, "Upload photos", true).getVisibility());
    activity.showPage("Ingest");
    assertEquals(View.GONE, find(root, "Upload photos", true).getVisibility());
    activity.showPage("Photos / Browse");
    assertEquals(View.VISIBLE, find(root, "Upload photos", true).getVisibility());
  }

  @Test
  @Config(qualifiers = "night")
  public void systemDarkModeUsesDarkPortalDrawer() {
    Settings settings = new Settings(RuntimeEnvironment.getApplication());
    settings.prefs.edit().putString("theme", "system").commit();
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    View root = activity.findViewById(android.R.id.content);
    find(root, "Open navigation", true).performClick();
    View drawer = (View) find(root, "Ingest", false).getParent();
    assertEquals(Color.rgb(23, 19, 26), ((ColorDrawable) drawer.getBackground()).getColor());
    settings.prefs.edit().clear().commit();
  }

  @Test
  @Config(sdk = 35)
  public void systemAccentUsesAndroidPaletteIndependentlyOfAppearance() {
    Settings settings = new Settings(RuntimeEnvironment.getApplication());
    settings.prefs.edit().putString("theme", "light").putString("accent", "system").commit();
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    View root = activity.findViewById(android.R.id.content);
    View toolbar = (View) find(root, "Open navigation", true).getParent();
    assertEquals(activity.getColor(android.R.color.system_accent1_800),
        ((ColorDrawable) toolbar.getBackground()).getColor());
    find(root, "Open navigation", true).performClick();
    View drawer = (View) find(root, "Ingest", false).getParent();
    assertEquals(Color.WHITE, ((ColorDrawable) drawer.getBackground()).getColor());
    settings.prefs.edit().clear().commit();
  }

  @Test
  public void drawerKeepsBottomActionsSeparateFromScrollableSections() {
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    View root = activity.findViewById(android.R.id.content);
    find(root, "Open navigation", true).performClick();
    TextView ingest = (TextView) find(root, "Ingest", false);
    TextView settings = (TextView) find(root, "Settings", false);
    TextView review = (TextView) find(root, "Review", false);
    assertNotNull(ingest);
    assertNotNull(settings);
    assertNotNull(review);
    assertSame(ingest.getParent(), settings.getParent());
    LinearLayout drawer = (LinearLayout) ingest.getParent();
    assertTrue(((FrameLayout.LayoutParams) drawer.getLayoutParams()).topMargin >= activity.dp(56));
    assertTrue(drawer.getChildAt(0) instanceof ScrollView);
    assertSame(ingest, drawer.getChildAt(1));
    assertSame(settings, drawer.getChildAt(2));
    assertNotNull(ingest.getCompoundDrawables()[0]);
    assertNotNull(settings.getCompoundDrawables()[0]);
    assertNotNull(review.getCompoundDrawables()[0]);
    assertEquals("Review, collapsed", review.getContentDescription());
    review.performClick();
    assertEquals("Review, expanded", review.getContentDescription());
    assertNotNull(find(root, "Suggested Deletions", false));
    assertSame(ingest, drawer.getChildAt(1));
  }

  @Test
  public void settingsKeepsSidebarAndPreviousPageAcrossRecreation() {
    ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
    MainActivity activity = controller.get();
    activity.showPage("Text / Browse");
    View root = activity.findViewById(android.R.id.content);
    find(root, "Open navigation", true).performClick();
    find(root, "Settings", false).performClick();
    assertNotNull(find(root, "Ingest", false));
    assertEquals(SettingsActivity.class.getName(),
        org.robolectric.Shadows.shadowOf(activity).getNextStartedActivity().getComponent().getClassName());
    Bundle state = new Bundle();
    controller.saveInstanceState(state).pause().stop().destroy();
    controller = Robolectric.buildActivity(MainActivity.class).create(state).start().restoreInstanceState(state).resume().visible();
    try {
      root = controller.get().findViewById(android.R.id.content);
      assertNotNull(find(root, "Ingest", false));
      assertEquals(View.GONE, find(root, "Upload photos", true).getVisibility());
    } finally {
      controller.pause().stop().destroy();
    }
  }

  @Test
  public void ingestShowsOnlyThisDevicesActiveUploadProgress() {
    String upload = UploadProgress.begin(100);
    try {
      UploadProgress.update(upload, 40);
      MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
      activity.showPage("Ingest");
      View root = activity.findViewById(android.R.id.content);
      TextView label = (TextView) find(root, "Device uploads: 40%", false);
      assertNotNull(label);
      ViewGroup layout = (ViewGroup) label.getParent();
      ProgressBar bar = (ProgressBar) layout.getChildAt(layout.indexOfChild(label) + 1);
      assertEquals(40, bar.getProgress());
      UploadProgress.finish(upload);
      org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
          .idleFor(java.time.Duration.ofMillis(250));
      assertNotNull(find(root, "Device uploads: idle", false));
      assertEquals(0, bar.getProgress());
      activity.finish();
    } finally {
      UploadProgress.finish(upload);
    }
  }

  @Test
  public void addButtonOffersDevicePickerOrUrl() {
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    View root = activity.findViewById(android.R.id.content);
    find(root, "Upload photos", true).performClick();
    android.app.AlertDialog dialog =
        (android.app.AlertDialog) ShadowAlertDialog.getLatestAlertDialog();
    assertEquals("From device", dialog.getListView().getAdapter().getItem(0));
    assertEquals("By URL", dialog.getListView().getAdapter().getItem(1));
    dialog.getListView().performItemClick(dialog.getListView().getChildAt(0), 0, 0);
    android.content.Intent intent = org.robolectric.Shadows.shadowOf(activity).getNextStartedActivityForResult().intent;
    assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, intent.getAction());
    assertEquals("image/*", intent.getType());
    assertTrue(intent.getBooleanExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE, false));
  }
}
