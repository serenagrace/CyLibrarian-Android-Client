package io.serenegrace.cylibrarian;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.view.ViewGroup;
import android.view.MotionEvent;
import android.os.Bundle;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.view.WindowInsets;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.ConnectException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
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
  @Test
  public void drawerTracksReversibleSwipeBeforeClosing() throws Exception {
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    View root = activity.findViewById(android.R.id.content);
    find(root, "Open navigation", true).performClick();
    Field drawerField = MainActivity.class.getDeclaredField("drawer");
    drawerField.setAccessible(true);
    View drawer = (View) drawerField.get(activity);
    long time = android.os.SystemClock.uptimeMillis();
    MotionEvent down = MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, activity.dp(250), 100, 0);
    MotionEvent left = MotionEvent.obtain(time, time + 10, MotionEvent.ACTION_MOVE, activity.dp(170), 100, 0);
    MotionEvent reverse = MotionEvent.obtain(time, time + 20, MotionEvent.ACTION_MOVE, activity.dp(230), 100, 0);
    MotionEvent up = MotionEvent.obtain(time, time + 30, MotionEvent.ACTION_UP, activity.dp(230), 100, 0);
    activity.dispatchTouchEvent(down);
    activity.dispatchTouchEvent(left);
    assertEquals(-activity.dp(80), drawer.getTranslationX(), 1);
    activity.dispatchTouchEvent(reverse);
    assertEquals(-activity.dp(20), drawer.getTranslationX(), 1);
    activity.dispatchTouchEvent(up);
    assertSame(drawer, drawerField.get(activity));
    down.recycle();
    left.recycle();
    reverse.recycle();
    up.recycle();
  }

  @Test
  public void pullAtTopRefreshesBrowse() throws Exception {
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    Method touch = MainActivity.class.getDeclaredMethod("selectionTouch", MotionEvent.class);
    touch.setAccessible(true);
    Field spinnerField = MainActivity.class.getDeclaredField("pullSpinner");
    spinnerField.setAccessible(true);
    Field generationField = MainActivity.class.getDeclaredField("generation");
    generationField.setAccessible(true);
    int generation = generationField.getInt(activity);
    long time = android.os.SystemClock.uptimeMillis();
    MotionEvent down = MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, activity.dp(30), activity.dp(20), 0);
    MotionEvent move = MotionEvent.obtain(time, time + 10, MotionEvent.ACTION_MOVE, activity.dp(30), activity.dp(120), 0);
    MotionEvent up = MotionEvent.obtain(time, time + 20, MotionEvent.ACTION_UP, activity.dp(30), activity.dp(120), 0);
    touch.invoke(activity, down);
    touch.invoke(activity, move);
    assertEquals(View.VISIBLE, ((View) spinnerField.get(activity)).getVisibility());
    touch.invoke(activity, up);
    assertTrue(generationField.getInt(activity) > generation);
    down.recycle();
    move.recycle();
    up.recycle();
  }

  private void waitFor(BooleanSupplier condition) throws Exception {
    for (int i = 0; i < 200; i++) {
      org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
      if (condition.getAsBoolean()) return;
      Thread.sleep(20);
    }
    assertTrue("Timed out waiting for background request", condition.getAsBoolean());
  }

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
  public void failedBrowseBacksOffAndResumesAfterPause() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse().setResponseCode(204)
          .addHeader("Set-Cookie", "__Secure-canalave=session; Path=/canalave; Secure"));
      server.start();
      AtomicInteger attempts = new AtomicInteger();
      OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
        if (chain.request().url().encodedPath().endsWith("/browse")) {
          attempts.incrementAndGet();
          throw new ConnectException("Failed to connect to /192.0.2.1:443");
        }
        return chain.proceed(chain.request());
      }).build();
      ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
      MainActivity activity = controller.get();
      Field sessionField = MainActivity.class.getDeclaredField("session");
      sessionField.setAccessible(true);
      ((ArchiveSession) sessionField.get(activity)).close();
      ArchiveSession session = new ArchiveSession(activity);
      Field apiField = ArchiveSession.class.getDeclaredField("api");
      apiField.setAccessible(true);
      apiField.set(session, new ArchiveApi(
          server.url("/").toString().replaceAll("/$", ""), "", client));
      sessionField.set(activity, session);
      try {
        activity.showPage("Photos / Browse");
        Field adapterField = MainActivity.class.getDeclaredField("adapter");
        adapterField.setAccessible(true);
        Object adapter = adapterField.get(activity);
        Field retriesField = adapter.getClass().getDeclaredField("retryAfter");
        retriesField.setAccessible(true);
        Map<?, ?> retries = (Map<?, ?>) retriesField.get(adapter);
        waitFor(() -> !retries.isEmpty());
        assertEquals(2, attempts.get());
        Method load = adapter.getClass().getDeclaredMethod("load", int.class, boolean.class);
        load.setAccessible(true);
        for (int i = 0; i < 10; i++) load.invoke(adapter, 0, true);
        assertEquals(2, attempts.get());
        assertNotNull(find(activity.findViewById(android.R.id.content),
            "Unable to connect to Canalave Server", false));
        controller.pause();
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            .idleFor(Duration.ofSeconds(3));
        assertEquals(2, attempts.get());
        controller.resume();
        waitFor(() -> attempts.get() > 2);
      } finally {
        controller.pause().stop().destroy();
      }
    }
  }

  @Test
  public void toolbarUsesCenteredWhiteIconsOnSolidBackground() {
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    View root = activity.findViewById(android.R.id.content);
    for (String description : new String[] {"Open navigation", "Filter", "Search", "Upload photos and videos"}) {
      ImageButton button = (ImageButton) find(root, description, true);
      assertNotNull(button);
      assertEquals(ImageView.ScaleType.CENTER, button.getScaleType());
      assertEquals(Color.WHITE, button.getImageTintList().getDefaultColor());
      assertEquals(Color.TRANSPARENT, ((ColorDrawable) button.getBackground()).getColor());
      assertEquals(Color.rgb(29, 44, 64),
          ((ColorDrawable) ((View) button.getParent()).getBackground()).getColor());
    }
    assertNotNull(find(root, "Canalave", false));
    assertEquals(Color.rgb(29, 44, 64), activity.getWindow().getStatusBarColor());
    activity.showPage("Text / Browse");
    assertNotNull(find(root, "Canalave", false));
    assertEquals(View.GONE, find(root, "Upload photos and videos", true).getVisibility());
    activity.showPage("Photos / Archive");
    assertEquals(View.GONE, find(root, "Upload photos and videos", true).getVisibility());
    activity.showPage("Review / Pending");
    assertEquals(View.GONE, find(root, "Upload photos and videos", true).getVisibility());
    activity.showPage("Ingest");
    assertEquals(View.GONE, find(root, "Upload photos and videos", true).getVisibility());
    activity.showPage("Photos / Browse");
    assertEquals(View.VISIBLE, find(root, "Upload photos and videos", true).getVisibility());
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
    FrameLayout activityRoot = (FrameLayout) ((ViewGroup) root).getChildAt(0);
    assertEquals(((ColorDrawable) toolbar.getBackground()).getColor(),
        ((ColorDrawable) activityRoot.getChildAt(0).getBackground()).getColor());
    find(root, "Open navigation", true).performClick();
    View drawer = (View) find(root, "Ingest", false).getParent();
    assertEquals(Color.WHITE, ((ColorDrawable) drawer.getBackground()).getColor());
    settings.prefs.edit().clear().commit();
  }

  @Test
  @Config(sdk = 35)
  public void drawerAndStatusBackgroundFollowChangingSystemInsets() {
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    View content = activity.findViewById(android.R.id.content);
    find(content, "Open navigation", true).performClick();
    LinearLayout drawer = (LinearLayout) find(content, "Settings", false).getParent();
    FrameLayout root = (FrameLayout) drawer.getParent();
    View shell = root.getChildAt(1);
    shell.dispatchApplyWindowInsets(new WindowInsets.Builder()
        .setSystemWindowInsets(Insets.of(0, 40, 0, 24)).build());
    FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) drawer.getLayoutParams();
    assertEquals(activity.dp(56) + 40, params.topMargin);
    assertEquals(0, params.bottomMargin);
    assertEquals(24, drawer.getPaddingBottom());
    View statusBackground = root.getChildAt(0);
    assertEquals(40, statusBackground.getLayoutParams().height);
    assertEquals(Appearance.toolbarColor(activity),
        ((ColorDrawable) statusBackground.getBackground()).getColor());
    shell.dispatchApplyWindowInsets(new WindowInsets.Builder()
        .setSystemWindowInsets(Insets.of(0, 30, 0, 10)).build());
    assertEquals(activity.dp(56) + 30, params.topMargin);
    assertEquals(10, drawer.getPaddingBottom());
    assertEquals(30, statusBackground.getLayoutParams().height);
  }

  @Test
  public void drawerKeepsBottomActionsSeparateFromScrollableSections() {
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    View root = activity.findViewById(android.R.id.content);
    find(root, "Open navigation", true).performClick();
    TextView ingest = (TextView) find(root, "Ingest", false);
    TextView settings = (TextView) find(root, "Settings", false);
    TextView review = (TextView) find(root, "Review", false);
    TextView media = (TextView) find(root, "Media", false);
    TextView text = (TextView) find(root, "Text", false);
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
    assertEquals("Media, expanded", media.getContentDescription());
    assertTrue(find(root, "Browse", false).isSelected());
    text.performClick();
    assertEquals("Media, collapsed", media.getContentDescription());
    assertEquals("Text, expanded", text.getContentDescription());
    assertEquals("Review, collapsed", review.getContentDescription());
    review.performClick();
    assertEquals("Text, collapsed", text.getContentDescription());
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
      assertEquals(View.GONE, find(root, "Upload photos and videos", true).getVisibility());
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
    find(root, "Upload photos and videos", true).performClick();
    android.app.AlertDialog dialog =
        (android.app.AlertDialog) ShadowAlertDialog.getLatestAlertDialog();
    assertEquals("From device", dialog.getListView().getAdapter().getItem(0));
    assertEquals("By URL", dialog.getListView().getAdapter().getItem(1));
    dialog.getListView().performItemClick(dialog.getListView().getChildAt(0), 0, 0);
    android.content.Intent intent = org.robolectric.Shadows.shadowOf(activity).getNextStartedActivityForResult().intent;
    assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, intent.getAction());
    assertEquals("*/*", intent.getType());
    assertArrayEquals(new String[] {"image/*", "video/*"},
        intent.getStringArrayExtra(android.content.Intent.EXTRA_MIME_TYPES));
    assertTrue(intent.getBooleanExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE, false));
  }
}
