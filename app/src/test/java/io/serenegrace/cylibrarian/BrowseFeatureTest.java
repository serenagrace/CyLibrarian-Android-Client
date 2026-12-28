package io.serenegrace.cylibrarian;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.job.JobScheduler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class BrowseFeatureTest {
  @Test public void bulkRemovalChoosesSurvivingVisibleOrPreviousAnchor() {
    Map<Integer, String> loaded = new HashMap<>();
    for (int i = 0; i < 15; i++) loaded.put(i, id(i));
    Set<String> removed = new HashSet<>();
    for (int i = 0; i < 8; i++) removed.add(id(i));
    removed.add(id(9));
    removed.add(id(10));
    assertEquals(11, BrowseSelection.anchor(loaded, removed, 9, 11));
    removed.add(id(11));
    assertEquals(8, BrowseSelection.anchor(loaded, removed, 9, 11));
  }

  private static Object field(Object target, String name) throws Exception {
    Field field = target.getClass().getDeclaredField(name);
    field.setAccessible(true);
    return field.get(target);
  }

  private static void set(Object target, String name, Object value) throws Exception {
    Field field = target.getClass().getDeclaredField(name);
    field.setAccessible(true);
    field.set(target, value);
  }

  private static void invoke(Object target, String name, Class<?>[] types, Object... args)
      throws Exception {
    Method method = target.getClass().getDeclaredMethod(name, types);
    method.setAccessible(true);
    method.invoke(target, args);
  }

  private static void waitFor(BooleanSupplier condition) throws Exception {
    for (int i = 0; i < 250; i++) {
      shadowOf(Looper.getMainLooper()).idle();
      if (condition.getAsBoolean()) return;
      Thread.sleep(20);
    }
    assertTrue("Timed out waiting for background request", condition.getAsBoolean());
  }

  private static String id(int number) {
    return String.format("00000000-0000-0000-0000-%012d", number);
  }

  private static final class Server extends Dispatcher {
    final List<String> operations = Collections.synchronizedList(new ArrayList<>());
    final Map<String, JSONObject> arguments = Collections.synchronizedMap(new HashMap<>());
    volatile boolean failSecond;
    volatile int statusCount;

    @Override public MockResponse dispatch(RecordedRequest request) {
      String path = request.getPath();
      if (path.endsWith("/login")) return new MockResponse().setResponseCode(204)
          .addHeader("Set-Cookie", "__Secure-canalave=session; Path=/canalave; Secure");
      try {
        String operation = path.substring(path.lastIndexOf('/') + 1);
        operations.add(operation);
        JSONObject args = new JSONObject(request.getBody().readUtf8());
        arguments.put(operation, args);
        if (operation.equals("browse")) {
          int offset = args.optInt("offset");
          JSONArray items = new JSONArray();
          for (int i = offset; i < Math.min(offset + 30, 90); i++)
            items.put(new JSONObject().put("id", id(i)).put("name", "Item " + i));
          return json(new JSONObject().put("total", 90).put("items", items)
              .put("timeline", new JSONArray()));
        }
        if (operation.equals("status")) {
          int number = ++statusCount;
          MockResponse response = json(new JSONObject()
              .put("state", "running").put("jobs", new JSONObject().put("processing", 1))
              .put("submission_jobs", new JSONObject().put("failed", 2))
              .put("analysis", new JSONObject().put("complete", 4).put("queued", 3))
              .put("connected_workers", 1).put("average_analysis_seconds", 65)
              .put("average_ingest_uptime_seconds", 3)
              .put("remote_worker_statistics", new JSONObject().put("files_processed", 8)
                  .put("average_seconds", 5).put("workers", new JSONArray().put(new JSONObject()
                      .put("id", "abcdefgh1234").put("files_processed", 8).put("average_seconds", 5))))
              .put("recent_jobs", new JSONArray().put(new JSONObject().put("id", "job1")
                  .put("name", "Example").put("status", "processing").put("processed", 4))));
          return number == 1 ? response.setBodyDelay(500, TimeUnit.MILLISECONDS) : response;
        }
        if (operation.equals("inbox-pending"))
          return json(new JSONObject().put("jobs", new JSONArray()));
        if (operation.equals("tag") || operation.equals("collection-change")
            || operation.equals("item-trash")) {
          operations.add(operation + ":" + args.optString("item_id"));
          JSONObject result = new JSONObject().put("found",
              !(failSecond && args.optString("item_id").equals(id(1))));
          if (operation.equals("tag")) result.put("applied_tags",
              new JSONArray().put(args.optString("tag_name"))).put("marked_nsfw", false);
          return json(result);
        }
        if (operation.equals("collections"))
          return json(new JSONObject().put("collections", new JSONArray()
              .put(new JSONObject().put("id", "archive").put("name", "Archive")
                  .put("system_role", "archive"))));
        if (operation.equals("tags")) return json(new JSONObject().put("tags", new JSONArray()));
        if (operation.equals("contributors")) return json(new JSONObject().put("contributors", new JSONArray()));
        if (operation.equals("face-groups") || operation.equals("face-gallery"))
          return json(new JSONObject().put("faces", new JSONArray()));
        if (operation.equals("trash") || operation.equals("pending-images"))
          return json(new JSONObject().put("items", new JSONArray()));
        return new MockResponse().setResponseCode(404);
      } catch (Exception error) {
        throw new AssertionError(error);
      }
    }
  }

  private static MockResponse json(JSONObject value) {
    return new MockResponse().setHeader("Content-Type", "application/json").setBody(value.toString());
  }

  private static void connect(MainActivity activity, MockWebServer server) throws Exception {
    ArchiveSession old = (ArchiveSession) field(activity, "session");
    old.close();
    ArchiveSession session = new ArchiveSession(activity);
    set(session, "api", new ArchiveApi(server.url("/").toString().replaceAll("/$", ""),
        "", new OkHttpClient()));
    set(activity, "session", session);
  }

  private static int count(View view, String text) {
    int total = view instanceof TextView && text.contentEquals(((TextView) view).getText()) ? 1 : 0;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) total += count(group.getChildAt(i), text);
    }
    return total;
  }

  private static boolean contains(View view, String text) {
    if (view instanceof TextView && ((TextView) view).getText().toString().contains(text)) return true;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) if (contains(group.getChildAt(i), text)) return true;
    }
    return false;
  }

  @Test public void leftSwipeClosesDrawerWithoutClosingOnVerticalScroll() throws Exception {
    ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
    MainActivity activity = controller.get();
    try {
      invoke(activity, "toggleDrawer", new Class<?>[0]);
      assertNotNull(field(activity, "drawer"));
      float density = activity.getResources().getDisplayMetrics().density;
      long now = android.os.SystemClock.uptimeMillis();
      MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 200 * density, 100 * density, 0);
      MotionEvent vertical = MotionEvent.obtain(now, now + 20, MotionEvent.ACTION_MOVE, 190 * density, 220 * density, 0);
      MotionEvent up = MotionEvent.obtain(now, now + 30, MotionEvent.ACTION_UP, 190 * density, 220 * density, 0);
      activity.dispatchTouchEvent(down);
      activity.dispatchTouchEvent(vertical);
      activity.dispatchTouchEvent(up);
      assertNotNull(field(activity, "drawer"));
      down.recycle(); vertical.recycle(); up.recycle();
      down = MotionEvent.obtain(now + 100, now + 100, MotionEvent.ACTION_DOWN, 200 * density, 100 * density, 0);
      MotionEvent left = MotionEvent.obtain(now + 100, now + 120, MotionEvent.ACTION_MOVE, 30 * density, 100 * density, 0);
      up = MotionEvent.obtain(now + 100, now + 130, MotionEvent.ACTION_UP, 30 * density, 100 * density, 0);
      activity.dispatchTouchEvent(down);
      activity.dispatchTouchEvent(left);
      activity.dispatchTouchEvent(up);
      assertNull(field(activity, "drawer"));
      down.recycle(); left.recycle(); up.recycle();
    } finally {
      controller.pause().stop().destroy();
    }
  }

  @Test public void backUsesSidebarThenExitsAndClosesManuallyOpenedSidebar() throws Exception {
    ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
    MainActivity activity = controller.get();
    try {
      invoke(activity, "toggleDrawer", new Class<?>[0]);
      activity.onBackPressed();
      assertNull(field(activity, "drawer"));
      assertFalse(activity.isFinishing());
      activity.showPage("Review / Pending");
      activity.onBackPressed();
      assertNotNull(field(activity, "drawer"));
      assertFalse(activity.isFinishing());
      activity.onBackPressed();
      assertTrue(activity.isFinishing());
    } finally {
      controller.pause().stop().destroy();
    }
    for (String page : new String[] {"Ingest", "Photos / Archive", "Photos / Collections", "Text / Trash"}) {
      controller = Robolectric.buildActivity(MainActivity.class).setup();
      activity = controller.get();
      try {
        activity.showPage(page);
        activity.onBackPressed();
        assertNotNull(page, field(activity, "drawer"));
        activity.onBackPressed();
        assertTrue(page, activity.isFinishing());
      } finally {
        controller.pause().stop().destroy();
      }
    }
    controller = Robolectric.buildActivity(MainActivity.class).setup();
    activity = controller.get();
    try {
      activity.onBackPressed();
      assertTrue(activity.isFinishing());
    } finally {
      controller.pause().stop().destroy();
    }
  }

  @Test public void returningFromSettingsMarksSidebarAsBackDestination() throws Exception {
    ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
    MainActivity activity = controller.get();
    try {
      invoke(activity, "toggleDrawer", new Class<?>[0]);
      activity.onActivityResult(3, Activity.RESULT_CANCELED, null);
      assertNotNull(field(activity, "drawer"));
      activity.onBackPressed();
      assertTrue(activity.isFinishing());
    } finally {
      controller.pause().stop().destroy();
    }
  }

  @Test public void backFromFileAndTextFinishesOnlyTheViewer() {
    for (String kind : new String[] {"media", "text"}) {
      android.content.Intent intent = new android.content.Intent(
          org.robolectric.RuntimeEnvironment.getApplication(), ItemActivity.class)
          .putExtra("id", id(1)).putExtra("kind", kind);
      ActivityController<ItemActivity> controller = Robolectric.buildActivity(ItemActivity.class, intent).setup();
      ItemActivity activity = controller.get();
      try {
        activity.onBackPressed();
        assertTrue(activity.isFinishing());
      } finally {
        controller.pause().stop().destroy();
      }
    }
  }

  @Test public void captureDateLabelsDoNotUseIngestOrFileDates() throws Exception {
    assertEquals("No Date", MainActivity.displayDate(new JSONObject()
        .put("date", "2025-01-01").put("date_source", "ingest")));
    assertEquals("No Date", MainActivity.displayDate(new JSONObject()
        .put("date", "2025-01-01").put("date_source", "file")));
    assertEquals("2020-03-04", MainActivity.displayDate(new JSONObject()
        .put("date", "2020-03-04").put("date_source", "capture")));
  }

  @Test public void tagDialogDisplaysNsfwClassification() throws Exception {
    android.content.Intent intent = new android.content.Intent(
        org.robolectric.RuntimeEnvironment.getApplication(), ItemActivity.class)
        .putExtra("id", id(1)).putExtra("kind", "media");
    ActivityController<ItemActivity> controller = Robolectric.buildActivity(ItemActivity.class, intent).setup();
    ItemActivity activity = controller.get();
    try {
      set(activity, "item", new JSONObject().put("classification", "nsfw")
          .put("tags", new JSONArray().put("example").put("nsfw")));
      invoke(activity, "tags", new Class<?>[0]);
      android.app.AlertDialog dialog =
          (android.app.AlertDialog) org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
      View root = dialog.getWindow().getDecorView();
      assertEquals(1, count(root, "Remove nsfw"));
      assertEquals(1, count(root, "Remove example"));
      dialog.dismiss();

      set(activity, "item", new JSONObject().put("classification", "unknown")
          .put("tags", new JSONArray()));
      invoke(activity, "tags", new Class<?>[0]);
      dialog = (android.app.AlertDialog) org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
      assertEquals(0, count(dialog.getWindow().getDecorView(), "Remove nsfw"));
      dialog.dismiss();
    } finally {
      controller.pause().stop().destroy();
    }
  }

  @Test public void videoOverlaysUseTheSeriesCoverOrIndividualFilename() throws Exception {
    assertTrue(MainActivity.videoCover(new JSONObject().put("name", "clip.mp4")
        .put("cover_name", JSONObject.NULL)));
    assertTrue(MainActivity.videoCover(new JSONObject().put("name", "series")
        .put("cover_name", "cover.mov")));
    assertFalse(MainActivity.videoCover(new JSONObject().put("name", "photo.jpg")
        .put("cover_name", JSONObject.NULL)));
  }

  @Test public void ingestExplainsMissingTimingsAndUntimedWorkers() throws Exception {
    JSONObject untimed = new JSONObject().put("files_processed", 2)
        .put("untimed_files", 2).put("average_seconds", JSONObject.NULL);
    JSONObject data = new JSONObject().put("analysis_eta_seconds", JSONObject.NULL)
        .put("analysis_eta_reason", "No timed analysis samples")
        .put("average_analysis_seconds", JSONObject.NULL)
        .put("average_ingest_uptime_seconds", JSONObject.NULL)
        .put("remote_worker_statistics", untimed);
    String result = IngestStatus.format(data);
    assertTrue(result.contains("Analysis queue ETA: No timed analysis samples"));
    assertTrue(result.contains("Average local processing time this uptime: No timed local completions"));
    assertTrue(result.contains("No timing reported; update the worker"));
  }

  @Test public void inlineSearchSubmitsFromKeyboardFollowsScrollAndClears() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.setDispatcher(new Server());
      server.start();
      ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
      MainActivity activity = controller.get();
      connect(activity, server);
      try {
        activity.showPage("Photos / Browse");
        ((View) field(activity, "searchButton")).performClick();
        View searchBar = (View) field(activity, "searchBar");
        EditText input = (EditText) field(activity, "searchInput");
        assertEquals(View.VISIBLE, searchBar.getVisibility());
        input.setText("garden");
        input.onEditorAction(EditorInfo.IME_ACTION_SEARCH);
        assertEquals("garden", field(activity, "query"));
        assertEquals(View.VISIBLE, ((View) field(activity, "clearSearch")).getVisibility());
        set(activity, "searchScrollActive", true);
        set(activity, "searchLastFirst", 12);
        set(activity, "searchLastTop", 0);
        activity.updateSearchForScroll(12, -activity.dp(8));
        activity.updateSearchForScroll(12, -activity.dp(5));
        assertEquals(View.VISIBLE, searchBar.getVisibility());
        activity.updateSearchForScroll(12, -activity.dp(50));
        assertEquals(View.GONE, searchBar.getVisibility());
        set(activity, "searchScrollAdjusting", false);
        set(activity, "searchLastFirst", 12);
        set(activity, "searchLastTop", -activity.dp(50));
        activity.updateSearchForScroll(12, -activity.dp(42));
        activity.updateSearchForScroll(12, -activity.dp(45));
        assertEquals(View.GONE, searchBar.getVisibility());
        activity.updateSearchForScroll(12, 0);
        assertEquals(View.VISIBLE, searchBar.getVisibility());
        set(activity, "searchScrollAdjusting", false);
        GridView scrollGrid = (GridView) field(activity, "grid");
        int rowHeight = scrollGrid.getChildCount() == 0 ? activity.dp(120)
            : scrollGrid.getChildAt(0).getHeight() + scrollGrid.getVerticalSpacing();
        if (rowHeight <= 0) rowHeight = activity.dp(120);
        set(activity, "searchLastFirst", 12);
        set(activity, "searchLastTop", -rowHeight + activity.dp(2));
        activity.updateSearchForScroll(15, -activity.dp(1));
        assertEquals(View.VISIBLE, searchBar.getVisibility());
        activity.updateSearchForScroll(15, -activity.dp(49));
        assertEquals(View.GONE, searchBar.getVisibility());
        set(activity, "searchScrollAdjusting", true);
        activity.updateSearchForScroll(12, 0);
        assertEquals(View.GONE, searchBar.getVisibility());
        ((View) field(activity, "clearSearch")).performClick();
        assertEquals("", field(activity, "query"));
        assertEquals(View.GONE, searchBar.getVisibility());
      } finally {
        controller.pause().stop().destroy();
      }
    }
  }

  @Test public void nsfwModeScopesNonReviewRequestsButNotReview() throws Exception {
    Settings settings = new Settings(org.robolectric.RuntimeEnvironment.getApplication());
    settings.prefs.edit().clear().putBoolean("developer_mode", true)
        .putBoolean("include_nsfw", true).commit();
    try (MockWebServer server = new MockWebServer()) {
      Server dispatcher = new Server();
      server.setDispatcher(dispatcher);
      server.start();
      ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
      MainActivity activity = controller.get();
      connect(activity, server);
      try {
        String[][] pages = {
          {"Photos / Browse", "browse"}, {"Photos / Collections", "collections"},
          {"Photos / Contributors", "contributors"}, {"Photos / Tags", "tags"},
          {"Photos / Faces", "face-groups"}, {"Photos / Trash", "trash"}
        };
        for (String[] page : pages) {
          dispatcher.arguments.remove(page[1]);
          activity.showPage(page[0]);
          waitFor(() -> dispatcher.arguments.containsKey(page[1]));
          assertTrue(page[1], dispatcher.arguments.get(page[1]).optBoolean("nsfw_only"));
        }
        activity.showPage("Review / Pending");
        waitFor(() -> dispatcher.arguments.containsKey("pending-images"));
        assertTrue(dispatcher.arguments.get("pending-images").optBoolean("include_nsfw"));
        assertFalse(dispatcher.arguments.get("pending-images").optBoolean("nsfw_only"));
        activity.openItem(new JSONObject().put("id", id(1)), "media");
        assertTrue(shadowOf(activity).getNextStartedActivityForResult().intent
            .getBooleanExtra("review_context", false));
        settings.prefs.edit().putBoolean("include_nsfw", false).commit();
        dispatcher.arguments.remove("browse");
        activity.showPage("Photos / Browse");
        waitFor(() -> dispatcher.arguments.containsKey("browse"));
        assertFalse(dispatcher.arguments.get("browse").optBoolean("nsfw_only"));
      } finally {
        controller.pause().stop().destroy();
      }
    } finally {
      settings.prefs.edit().clear().commit();
    }
  }

  @Test public void returningFromDetailsKeepsLoadedPagesAndGridForBothKinds() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      Server dispatcher = new Server();
      server.setDispatcher(dispatcher);
      server.start();
      ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
      MainActivity activity = controller.get();
      connect(activity, server);
      try {
        for (String page : new String[] {"Text / Browse", "Photos / Browse"}) {
          activity.showPage(page);
          Object adapter = field(activity, "adapter");
          @SuppressWarnings("unchecked") Map<Integer, JSONObject> items =
              (Map<Integer, JSONObject>) field(adapter, "items");
          waitFor(() -> items.size() >= 30);
          GridView grid = (GridView) field(activity, "grid");
          View root = activity.findViewById(android.R.id.content);
          root.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
              View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
          root.layout(0, 0, 480, 800);
          grid.setSelection(15);
          root.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
              View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
          root.layout(0, 0, 480, 800);
          grid.scrollListBy(37);
          int first = grid.getFirstVisiblePosition();
          int top = grid.getChildAt(0).getTop();
          int loaded = items.size();
          int requests = Collections.frequency(dispatcher.operations, "browse");
          activity.onActivityResult(1, Activity.RESULT_CANCELED, null);
          assertSame(adapter, field(activity, "adapter"));
          assertSame(grid, field(activity, "grid"));
          assertEquals(first, grid.getFirstVisiblePosition());
          assertEquals(top, grid.getChildAt(0).getTop());
          assertEquals(loaded, items.size());
          assertEquals(requests, Collections.frequency(dispatcher.operations, "browse"));
        }
      } finally {
        controller.pause().stop().destroy();
      }
    }
  }

  @Test public void rangeResolvesMissingPagesAndUsesMajorityWithoutIndividualToggles() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      Server dispatcher = new Server();
      server.setDispatcher(dispatcher);
      server.start();
      ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
      MainActivity activity = controller.get();
      connect(activity, server);
      try {
        activity.showPage("Text / Browse");
        Object adapter = field(activity, "adapter");
        @SuppressWarnings("unchecked") Map<Integer, JSONObject> items =
            (Map<Integer, JSONObject>) field(adapter, "items");
        waitFor(() -> items.size() >= 30);
        @SuppressWarnings("unchecked") Set<String> selected = (Set<String>) field(activity, "selected");
        selected.add(id(0));
        set(activity, "selecting", true);
        set(activity, "touchStart", 0);
        set(activity, "rangeEnd", 65);
        set(activity, "rangeNewSelection", false);
        invoke(activity, "finishRange", new Class<?>[0]);
        waitFor(() -> !(boolean) uncheckedField(activity, "selectionBusy"));
        assertEquals(66, selected.size());
        assertTrue(items.containsKey(65));
        assertTrue(Collections.frequency(dispatcher.operations, "browse") >= 3);
        set(activity, "touchStart", 2);
        set(activity, "rangeEnd", 5);
        invoke(activity, "finishRange", new Class<?>[0]);
        waitFor(() -> !(boolean) uncheckedField(activity, "selectionBusy"));
        for (int i = 2; i <= 5; i++) assertFalse(selected.contains(id(i)));
        assertTrue(selected.contains(id(1)));
        assertTrue(selected.contains(id(6)));
        Set<String> tie = new HashSet<>();
        tie.add("a");
        BrowseSelection.applyRange(tie, java.util.Arrays.asList("a", "b"));
        assertEquals(new HashSet<>(java.util.Arrays.asList("a", "b")), tie);
      } finally {
        controller.pause().stop().destroy();
      }
    }
  }

  @Test public void changedDetailRefreshesWhileRestoringGridPosition() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.setDispatcher(new Server());
      server.start();
      ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
      MainActivity activity = controller.get();
      connect(activity, server);
      try {
        activity.showPage("Text / Browse");
        Object adapter = field(activity, "adapter");
        @SuppressWarnings("unchecked") Map<Integer, JSONObject> items =
            (Map<Integer, JSONObject>) field(adapter, "items");
        waitFor(() -> items.size() >= 30);
        View root = activity.findViewById(android.R.id.content);
        root.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 480, 800);
        GridView grid = (GridView) field(activity, "grid");
        grid.setSelection(15);
        root.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 480, 800);
        grid.scrollListBy(37);
        int first = grid.getFirstVisiblePosition();
        int top = grid.getChildAt(0).getTop();
        activity.onActivityResult(1, Activity.RESULT_OK, null);
        assertEquals(top, field(activity, "pendingTop"));
        Object refreshed = field(activity, "adapter");
        assertNotSame(adapter, refreshed);
        @SuppressWarnings("unchecked") Map<Integer, JSONObject> refreshedItems =
            (Map<Integer, JSONObject>) field(refreshed, "items");
        waitFor(() -> refreshedItems.size() >= 30);
        GridView restored = (GridView) field(activity, "grid");
        waitFor(() -> restored.getChildCount() > 0 && !restored.isLayoutRequested());
        assertEquals(first, restored.getFirstVisiblePosition());
        assertEquals(top, restored.getChildAt(0).getTop());
      } finally {
        controller.pause().stop().destroy();
      }
    }
  }

  private static Object uncheckedField(Object target, String name) {
    try { return field(target, name); } catch (Exception error) { throw new AssertionError(error); }
  }

  @Test public void trashKeepsFilteredBrowseLoaded() throws Exception {
    filteredMutationKeepsBrowseLoaded("item-trash", "", true);
  }

  @Test public void taggingKeepsFilteredBrowseLoaded() throws Exception {
    filteredMutationKeepsBrowseLoaded("tag", "test", false);
  }

  private void filteredMutationKeepsBrowseLoaded(String operation, String tag, boolean removes) throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      Server dispatcher = new Server();
      server.setDispatcher(dispatcher);
      server.start();
      ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
      MainActivity activity = controller.get();
      connect(activity, server);
      try {
        activity.showPage("Text / Browse");
        Object adapter = field(activity, "adapter");
        @SuppressWarnings("unchecked") Map<Integer, JSONObject> items =
            (Map<Integer, JSONObject>) field(adapter, "items");
        waitFor(() -> items.size() >= 30);
        set(activity, "query", "shirt");
        @SuppressWarnings("unchecked") Set<String> selected = (Set<String>) field(activity, "selected");
        selected.add(id(0));
        set(activity, "selecting", true);
        int requests = Collections.frequency(dispatcher.operations, "browse");
        invoke(activity, "applySelection", new Class<?>[] {String.class, String.class, boolean.class}, operation, tag, removes);
        waitFor(() -> !(boolean) uncheckedField(activity, "selectionBusy"));
        assertSame(adapter, field(activity, "adapter"));
        assertEquals(id(removes ? 1 : 0), items.get(0).optString("id"));
        assertEquals(requests, Collections.frequency(dispatcher.operations, "browse"));
      } finally {
        controller.pause().stop().destroy();
      }
    }
  }

  @Test public void bulkPartialFailureLeavesFailedItemsSelected() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      Server dispatcher = new Server();
      dispatcher.failSecond = true;
      server.setDispatcher(dispatcher);
      server.start();
      ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
      MainActivity activity = controller.get();
      connect(activity, server);
      try {
        activity.showPage("Text / Browse");
        @SuppressWarnings("unchecked") Set<String> selected = (Set<String>) field(activity, "selected");
        selected.add(id(0));
        selected.add(id(1));
        selected.add(id(2));
        set(activity, "selecting", true);
        invoke(activity, "applySelection", new Class<?>[] {String.class, String.class, boolean.class}, "tag", "test", false);
        waitFor(() -> !(boolean) uncheckedField(activity, "selectionBusy"));
        assertEquals(Collections.singleton(id(1)), selected);
        for (int i = 0; i < 3; i++) assertTrue(dispatcher.operations.contains("tag:" + id(i)));
      } finally {
        controller.pause().stop().destroy();
      }
    }
  }

  @Test public void longPressTapAndDragSelectGridItems() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.setDispatcher(new Server());
      server.start();
      ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
      MainActivity activity = controller.get();
      connect(activity, server);
      try {
        activity.showPage("Text / Browse");
        Object adapter = field(activity, "adapter");
        @SuppressWarnings("unchecked") Map<Integer, JSONObject> items =
            (Map<Integer, JSONObject>) field(adapter, "items");
        waitFor(() -> items.size() >= 30);
        View root = activity.findViewById(android.R.id.content);
        root.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 480, 800);
        GridView grid = (GridView) field(activity, "grid");
        assertTrue(grid.getChildCount() >= 3);
        View first = grid.getChildAt(0);
        View third = grid.getChildAt(2);
        float x1 = (first.getLeft() + first.getRight()) / 2f;
        float y1 = (first.getTop() + first.getBottom()) / 2f;
        float x3 = (third.getLeft() + third.getRight()) / 2f;
        float y3 = (third.getTop() + third.getBottom()) / 2f;
        assertEquals("Third cell hit", 2, grid.pointToPosition((int) x3, (int) y3));
        long start = android.os.SystemClock.uptimeMillis();
        send(grid, start, start, MotionEvent.ACTION_DOWN, x1, y1);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ViewConfiguration.getLongPressTimeout() + 10));
        @SuppressWarnings("unchecked") Set<String> selected = (Set<String>) field(activity, "selected");
        assertTrue(selected.contains(id(0)));
        root.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 480, 800);
        send(grid, start, start + 600, MotionEvent.ACTION_MOVE, x3, y3);
        assertTrue("Long press should continue tracking the drag", (boolean) field(activity, "rangeDragging"));
        assertEquals("Drag should reach third cell", 2, field(activity, "rangeEnd"));
        send(grid, start, start + 610, MotionEvent.ACTION_UP, x3, y3);
        waitFor(() -> !(boolean) uncheckedField(activity, "selectionBusy"));
        assertTrue(selected.contains(id(0)));
        assertTrue(selected.contains(id(1)));
        assertTrue(selected.contains(id(2)));
        root.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 480, 800);
        View secondCell = grid.getChildAt(1);
        float x2 = (secondCell.getLeft() + secondCell.getRight()) / 2f;
        float y2 = (secondCell.getTop() + secondCell.getBottom()) / 2f;
        long tap = android.os.SystemClock.uptimeMillis();
        send(grid, tap, tap, MotionEvent.ACTION_DOWN, x2, y2);
        send(grid, tap, tap + 20, MotionEvent.ACTION_UP, x2, y2);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
        assertFalse(selected.contains(id(1)));
        assertEquals(2, selected.size());
        root.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 480, 800);
        long second = android.os.SystemClock.uptimeMillis();
        send(grid, second, second, MotionEvent.ACTION_DOWN, x1, y1);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ViewConfiguration.getLongPressTimeout() + 10));
        send(grid, second, second + 600, MotionEvent.ACTION_MOVE, x1, grid.getHeight() - 1);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        assertTrue("Dragging near bottom scrolls the grid", grid.getFirstVisiblePosition() > 0);
        send(grid, second, second + 1700, MotionEvent.ACTION_UP, x1, grid.getHeight() - 1);
        waitFor(() -> !(boolean) uncheckedField(activity, "selectionBusy"));
      } finally {
        controller.pause().stop().destroy();
      }
    }
  }

  @Test public void archiveAndTrashActOnEverySelectedItem() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      Server dispatcher = new Server();
      server.setDispatcher(dispatcher);
      server.start();
      ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
      MainActivity activity = controller.get();
      connect(activity, server);
      try {
        activity.showPage("Text / Browse");
        @SuppressWarnings("unchecked") Set<String> selected = (Set<String>) field(activity, "selected");
        selected.add(id(0));
        selected.add(id(1));
        set(activity, "selecting", true);
        invoke(activity, "chooseSelectionCollection", new Class<?>[] {boolean.class}, true);
        waitFor(() -> dispatcher.operations.contains("collection-change:" + id(0))
            && dispatcher.operations.contains("collection-change:" + id(1))
            && !(boolean) uncheckedField(activity, "selectionBusy"));
        selected.add(id(0));
        selected.add(id(1));
        set(activity, "selecting", true);
        invoke(activity, "confirmTrashSelection", new Class<?>[0]);
        android.app.AlertDialog dialog =
            (android.app.AlertDialog) org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
        waitFor(() -> dispatcher.operations.contains("item-trash:" + id(0))
            && dispatcher.operations.contains("item-trash:" + id(1))
            && !(boolean) uncheckedField(activity, "selectionBusy"));
      } finally {
        controller.pause().stop().destroy();
      }
    }
  }

  private static void send(GridView grid, long down, long time, int action, float x, float y) {
    MotionEvent event = MotionEvent.obtain(down, time, action, x, y, 0);
    grid.dispatchTouchEvent(event);
    event.recycle();
  }

  @Test public void ingestRefreshDoesNotDuplicateControlsAndShowsPortalAndBackupStatus() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      Server dispatcher = new Server();
      server.setDispatcher(dispatcher);
      server.start();
      ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
      MainActivity activity = controller.get();
      connect(activity, server);
      Settings settings = new Settings(activity);
      settings.prefs.edit().putBoolean("paused", true).putString("status", "Scanned 42 photos.").commit();
      try {
        activity.showPage("Ingest");
        View root = activity.findViewById(android.R.id.content);
        assertTrue(contains(root, "Scanned 42 photos."));
        assertTrue(contains(root, "Background scheduling: paused."));
        click(root, "Refresh");
        click(root, "Refresh");
        waitFor(() -> contains(root, "Worker abcdefgh: 8 files; average time: 5s"));
        Thread.sleep(600);
        shadowOf(Looper.getMainLooper()).idle();
        for (String label : new String[] {"Refresh", "Resume", "Pause", "Stop", "Scan now"})
          assertEquals(label, 1, count(root, label));
        assertTrue(contains(root, "Average analysis time: 1m 5s"));
        assertTrue(contains(root, "job1 Example: processing (4 entries)"));
        assertTrue(contains(root, "Submission jobs: failed: 2"));
        click(root, "Scan now");
        assertNotNull(activity.getSystemService(JobScheduler.class).getPendingJob(BackupJob.MANUAL_JOB_ID));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250));
      } finally {
        BackupJob.cancel(activity);
        settings.prefs.edit().clear().commit();
        controller.pause().stop().destroy();
      }
    }
  }

  private static boolean click(View view, String text) {
    if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) {
      view.performClick();
      return true;
    }
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) if (click(group.getChildAt(i), text)) return true;
    }
    return false;
  }
}
