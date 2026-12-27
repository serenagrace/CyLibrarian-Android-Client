package io.serenegrace.cylibrarian;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

public final class MainActivity extends Activity {
  private ArchiveSession session;
  private FrameLayout root, content;
  private LinearLayout drawer, toolbar;
  private ImageButton searchButton, filterButton, uploadButton, menuButton;
  private ImageButton tagButton, collectionButton, archiveButton, trashButton, cancelButton;
  private TextView title, selectionCount;
  private GridView grid;
  private TextView browseStatus;
  private TimelineRail rail;
  private BrowseAdapter adapter;
  private String page = "Photos / Browse";
  private String kind = "media";
  private String query = "", from = "", to = "", included = "", excluded = "", contributors = "";
  private String collection;
  private boolean suggestedOnly;
  private int generation;
  private final Handler handler = new Handler();
  private long settingsRevision;
  private boolean nsfw;
  private String theme, accent;
  private int pendingPosition = -1, pendingTop;
  private final Set<String> selected = new HashSet<>();
  private boolean selecting, selectionBusy;
  private int touchStart = -1, rangeEnd = -1;
  private float touchX, touchY, downX, downY;
  private boolean rangeDragging, rangeNewSelection;

  @Override
  public void onCreate(Bundle state) {
    Settings settings = new Settings(this);
    theme = settings.prefs.getString("theme", "system");
    accent = settings.prefs.getString("accent", "canalave");
    applyTheme(theme);
    Appearance.applyAccent(this);
    super.onCreate(state);
    session = new ArchiveSession(this);
    settingsRevision = settings.prefs.getLong("revision", 0);
    nsfw = session.nsfw();
    root = new FrameLayout(this);
    LinearLayout shell = new LinearLayout(this);
    shell.setOrientation(LinearLayout.VERTICAL);
    shell.setOnApplyWindowInsetsListener((v, insets) -> {
      v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
          insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
      return insets;
    });
    toolbar = new LinearLayout(this);
    toolbar.setGravity(Gravity.CENTER_VERTICAL);
    toolbar.setBackgroundColor(Appearance.toolbarColor(this));
    shell.addView(toolbar, new LinearLayout.LayoutParams(-1, dp(56)));
    menuButton = icon(R.drawable.ic_sidebar, "Open navigation");
    menuButton.setOnClickListener(v -> toggleDrawer());
    toolbar.addView(menuButton);
    title = new TextView(this);
    title.setTextSize(19);
    title.setTextColor(Color.WHITE);
    title.setText("Canalave");
    toolbar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    uploadButton = icon(R.drawable.ic_upload_add, "Upload photos");
    uploadButton.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Add photos")
        .setItems(new String[] {"From device", "By URL"}, (dialog, choice) -> {
          if (choice == 0) {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            picker.addCategory(Intent.CATEGORY_OPENABLE);
            picker.setType("image/*");
            picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(picker, 2);
          } else {
            submitUrl();
          }
        }).show());
    toolbar.addView(uploadButton);
    filterButton = icon(R.drawable.ic_filter, "Filter");
    filterButton.setOnClickListener(v -> filters());
    toolbar.addView(filterButton);
    searchButton = icon(R.drawable.ic_search, "Search");
    searchButton.setOnClickListener(v -> search());
    toolbar.addView(searchButton);
    tagButton = icon(R.drawable.ic_tag_add, "Add tag to selection");
    tagButton.setOnClickListener(v -> tagSelection());
    toolbar.addView(tagButton);
    collectionButton = icon(R.drawable.ic_add_collection, "Add selection to collection");
    collectionButton.setOnClickListener(v -> chooseSelectionCollection(false));
    toolbar.addView(collectionButton);
    selectionCount = new TextView(this);
    selectionCount.setTextColor(Color.WHITE);
    selectionCount.setGravity(Gravity.CENTER);
    selectionCount.setTextSize(18);
    toolbar.addView(selectionCount, new LinearLayout.LayoutParams(0, -2, 1));
    archiveButton = icon(R.drawable.ic_archive, "Archive selection");
    archiveButton.setOnClickListener(v -> chooseSelectionCollection(true));
    toolbar.addView(archiveButton);
    trashButton = icon(R.drawable.ic_trash, "Trash selection");
    trashButton.setOnClickListener(v -> confirmTrashSelection());
    toolbar.addView(trashButton);
    cancelButton = icon(R.drawable.ic_cancel, "Cancel selection");
    cancelButton.setOnClickListener(v -> cancelSelection());
    toolbar.addView(cancelButton);
    content = new FrameLayout(this);
    shell.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
    root.addView(shell);
    setContentView(root);
    if (state != null) {
      page = state.getString("page", page);
      query = state.getString("query", query);
      from = state.getString("from", from);
      to = state.getString("to", to);
      included = state.getString("included", included);
      excluded = state.getString("excluded", excluded);
      contributors = state.getString("contributors", contributors);
      collection = state.getString("collection");
      suggestedOnly = state.getBoolean("suggested_only", false);
      pendingPosition = state.getInt("browse_position", -1);
      pendingTop = state.getInt("browse_top", 0);
    }
    showPage(page);
    if ((state != null && state.getBoolean("navigation_open"))
        || (state == null && getIntent().getBooleanExtra("show_navigation", false))) {
      toggleDrawer();
    }
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    state.putString("page", page);
    state.putString("query", query);
    state.putString("from", from);
    state.putString("to", to);
    state.putString("included", included);
    state.putString("excluded", excluded);
    state.putString("contributors", contributors);
    state.putString("collection", collection);
    state.putBoolean("suggested_only", suggestedOnly);
    state.putBoolean("navigation_open", drawer != null);
    if (grid != null && adapter != null && adapter.requestGeneration == generation
        && grid.getChildCount() > 0) {
      state.putInt("browse_position", grid.getFirstVisiblePosition());
      state.putInt("browse_top", grid.getChildAt(0).getTop() - grid.getPaddingTop());
    }
    super.onSaveInstanceState(state);
  }

  private void applyTheme(String value) {
    if ("light".equals(value)) setTheme(android.R.style.Theme_Material_Light_NoActionBar);
    else if ("dark".equals(value)) setTheme(android.R.style.Theme_Material_NoActionBar);
    else {
      int mode = getResources().getConfiguration().uiMode
          & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
      setTheme(mode == android.content.res.Configuration.UI_MODE_NIGHT_YES
          ? android.R.style.Theme_Material_NoActionBar
          : android.R.style.Theme_Material_Light_NoActionBar);
    }
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (session == null) return;
    session.setForeground(true);
    Settings settings = new Settings(this);
    String currentTheme = settings.prefs.getString("theme", "system");
    if (!currentTheme.equals(theme)
        || !settings.prefs.getString("accent", "canalave").equals(accent)) {
      recreate();
      return;
    }
    long revision = settings.prefs.getLong("revision", 0);
    boolean currentNsfw = session.nsfw();
    if (revision != settingsRevision || currentNsfw != nsfw) {
      settingsRevision = revision;
      nsfw = currentNsfw;
      session.close();
      session = new ArchiveSession(this);
      showPage(page);
    }
    if (adapter != null && adapter.requestGeneration == generation) adapter.resumeRetries();
  }

  @Override
  protected void onPause() {
    if (session != null) session.setForeground(false);
    super.onPause();
  }

  @Override
  protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    if (requestCode == 1 && resultCode == RESULT_OK) refreshBrowse();
    if (requestCode == 2 && resultCode == RESULT_OK && data != null)
      ManualUpload.start(this, data);
  }

  @Override
  protected void onDestroy() {
    generation++;
    handler.removeCallbacksAndMessages(null);
    if (session != null) session.close();
    super.onDestroy();
  }

  int dp(float value) {
    return (int) (getResources().getDisplayMetrics().density * value + 0.5f);
  }

  private void submitUrl() {
    String contributor = new Settings(this).prefs.getString("contributor", "");
    if (contributor.isEmpty()) {
      android.widget.Toast.makeText(this, "Set a contributor in Settings first.",
          android.widget.Toast.LENGTH_LONG).show();
      return;
    }
    EditText input = new EditText(this);
    input.setSingleLine(true);
    input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
    new AlertDialog.Builder(this).setTitle("Submit URL").setView(input)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Submit", (dialog, which) -> {
          String url = input.getText().toString().trim();
          session.run(() -> session.call("submit-url", ArchiveSession.args(
              "url", url, "contributor", contributor)), result -> {
            String message = result.optString("status").equals("waiting_capture")
                ? "URL recorded, but this source is not supported for automatic capture."
                : "URL queued for ingest.";
            new AlertDialog.Builder(this).setMessage(message).setPositiveButton("OK", null).show();
          });
        }).show();
  }

  private ImageButton icon(int resource, String description) {
    ImageButton button = new ImageButton(this);
    button.setImageResource(resource);
    button.setImageTintList(ColorStateList.valueOf(Color.WHITE));
    button.setScaleType(ImageView.ScaleType.CENTER);
    button.setPadding(0, 0, 0, 0);
    button.setBackgroundColor(Color.TRANSPARENT);
    button.setContentDescription(description);
    button.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
    return button;
  }

  private void toggleDrawer() {
    if (drawer != null) {
      root.removeView(drawer);
      drawer = null;
      return;
    }
    drawer = new LinearLayout(this);
    drawer.setOrientation(LinearLayout.VERTICAL);
    boolean dark = "dark".equals(theme) || (!"light".equals(theme)
        && (getResources().getConfiguration().uiMode
            & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
            == android.content.res.Configuration.UI_MODE_NIGHT_YES);
    drawer.setBackgroundColor(dark ? Color.rgb(23, 19, 26) : Color.WHITE);
    ScrollView scroll = new ScrollView(this);
    LinearLayout options = new LinearLayout(this);
    options.setOrientation(LinearLayout.VERTICAL);
    scroll.addView(options);
    drawer.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    section(options, "Photos", new String[] {"Browse", "Archive", "Collections", "Contributors", "Tags", "Faces", "Trash"});
    section(options, "Text", new String[] {"Browse", "Trash"});
    section(options, "Review", new String[] {"Pending", "Tag Review", "Face Review", "Suggested Deletions"});
    bottomNav(drawer, "Ingest", R.drawable.ic_ingest);
    bottomNav(drawer, "Settings", R.drawable.ic_settings);
    FrameLayout.LayoutParams params =
        new FrameLayout.LayoutParams(dp(280), -1, Gravity.TOP | Gravity.START);
    android.view.WindowInsets insets = root.getRootWindowInsets();
    params.topMargin = dp(56) + (insets == null ? 0 : insets.getSystemWindowInsetTop());
    params.bottomMargin = insets == null ? 0 : insets.getSystemWindowInsetBottom();
    root.addView(drawer, params);
  }

  private void section(LinearLayout parent, String name, String[] children) {
    LinearLayout nested = new LinearLayout(this);
    nested.setOrientation(LinearLayout.VERTICAL);
    TextView header = nav(parent, name, null, false);
    header.setTypeface(Typeface.DEFAULT_BOLD);
    header.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_chevron_right, 0, 0, 0);
    header.setCompoundDrawablePadding(dp(8));
    header.setContentDescription(name + ", collapsed");
    header.setOnClickListener(v -> {
      boolean show = nested.getVisibility() != View.VISIBLE;
      nested.setVisibility(show ? View.VISIBLE : View.GONE);
      header.setCompoundDrawablesWithIntrinsicBounds(
          show ? R.drawable.ic_chevron_down : R.drawable.ic_chevron_right, 0, 0, 0);
      header.setContentDescription(name + (show ? ", expanded" : ", collapsed"));
    });
    for (String child : children) nav(nested, child, name + " / " + child, true);
    nested.setVisibility(View.GONE);
    parent.addView(nested);
  }

  private void bottomNav(LinearLayout parent, String name, int icon) {
    TextView view = nav(parent, name, name, false);
    view.setTypeface(Typeface.DEFAULT_BOLD);
    view.setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0);
    view.setCompoundDrawablePadding(dp(8));
  }

  private TextView nav(LinearLayout parent, String text, String target, boolean inset) {
    TextView view = new TextView(this);
    view.setText(text);
    view.setTextSize(16);
    view.setGravity(Gravity.CENTER_VERTICAL);
    view.setPadding(dp(inset ? 40 : 20), 0, dp(12), 0);
    parent.addView(view, new LinearLayout.LayoutParams(-1, dp(48)));
    if (target != null) view.setOnClickListener(v -> {
      if ("Settings".equals(target)) startActivity(new Intent(this, SettingsActivity.class));
      else {
        toggleDrawer();
        if (!target.equals(page)) {
          query = "";
          collection = null;
          from = to = included = excluded = contributors = "";
          suggestedOnly = false;
        }
        showPage(target);
      }
    });
    return view;
  }

  void showPage(String next) {
    cancelSelection();
    page = next;
    kind = page.startsWith("Text") ? "text" : "media";
    generation++;
    grid = null;
    adapter = null;
    rail = null;
    content.removeAllViews();
    boolean browse = page.endsWith(" / Browse") || page.equals("Photos / Archive");
    uploadButton.setVisibility(page.equals("Photos / Browse") ? View.VISIBLE : View.GONE);
    searchButton.setVisibility(browse ? View.VISIBLE : View.GONE);
    filterButton.setVisibility(browse ? View.VISIBLE : View.GONE);
    selectionToolbar();
    if (page.equals("Photos / Archive")) {
      int requestGeneration = generation;
      session.run(() -> session.call("collections", ArchiveSession.args(
          "item_kind", "media", "include_nsfw", session.nsfw())), result -> {
            if (generation != requestGeneration) return;
            JSONArray entries = result.optJSONArray("collections");
            if (entries != null) for (int i = 0; i < entries.length(); i++) {
              JSONObject entry = entries.optJSONObject(i);
              if (entry != null && "archive".equals(entry.optString("system_role"))) {
                collection = entry.optString("id");
                showBrowse();
                return;
              }
            }
            new AlertDialog.Builder(this).setMessage("Update the CyLibrarian server to use Archive.")
                .setPositiveButton("OK", null).show();
          });
    } else if (browse) showBrowse();
    else new OtherPages(this, session).show(page, content);
  }

  void browseSelection(String type, String value) {
    if ("collection".equals(type)) collection = value;
    if ("tag".equals(type)) included = value;
    if ("contributor".equals(type)) contributors = value;
    showPage("Photos / Browse");
  }

  int pageGeneration() {
    return generation;
  }

  boolean currentPage(int expected) {
    return generation == expected;
  }

  void openItem(JSONObject item, String itemKind) {
    Intent intent = new Intent(this, ItemActivity.class);
    intent.putExtra("id", item.optString("id", item.optString("item_id")));
    intent.putExtra("kind", itemKind);
    intent.putExtra("date", item.optString("date", ""));
    startActivityForResult(intent, 1);
  }

  private JSONArray csv(String text) {
    JSONArray array = new JSONArray();
    for (String value : text.split(",")) {
      if (!value.trim().isEmpty()) array.put(value.trim());
    }
    return array;
  }

  private JSONObject browseArguments(int offset, boolean timeline) {
    return ArchiveSession.args("item_kind", kind, "query", query, "offset", offset,
        "include_nsfw", session.nsfw(), "collection_id", collection,
        "date_from", from.isEmpty() ? null : from, "date_to", to.isEmpty() ? null : to,
        "include_tags", csv(included), "exclude_tags", csv(excluded),
        "contributors", csv(contributors), "chronological", "media".equals(kind),
        "timeline", timeline, "deletion_suggested", suggestedOnly);
  }

  private void showBrowse() {
    grid = new GridView(this);
    grid.setNumColumns(3);
    grid.setVerticalSpacing(dp(2));
    grid.setHorizontalSpacing(dp(2));
    adapter = new BrowseAdapter(generation);
    grid.setAdapter(adapter);
    grid.setOnItemClickListener((parent, view, position, id) -> {
      JSONObject item = adapter.items.get(position);
      if (item == null || selectionBusy) return;
      String itemId = item.optString("id");
      if (selecting) {
        if (!selected.add(itemId)) selected.remove(itemId);
        selectionToolbar();
        adapter.notifyDataSetChanged();
      } else openItem(item, kind);
    });
    grid.setOnTouchListener((view, event) -> selectionTouch(event));
    content.addView(grid, new FrameLayout.LayoutParams(-1, -1));
    browseStatus = new TextView(this);
    browseStatus.setText("Loading...");
    browseStatus.setGravity(Gravity.CENTER);
    content.addView(browseStatus, new FrameLayout.LayoutParams(-1, -1));
    grid.setEmptyView(browseStatus);
    if ("media".equals(kind)) {
      rail = new TimelineRail(this, position -> grid.setSelection(position - position % 3));
      rail.setVisibility(View.INVISIBLE);
      FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(dp(132), -1, Gravity.END);
      content.addView(rail, params);
      grid.setOnScrollListener(new AbsListView.OnScrollListener() {
        @Override public void onScrollStateChanged(AbsListView view, int state) {}
        @Override public void onScroll(AbsListView view, int first, int visible, int total) {
          if (adapter == null || adapter.total == 0) return;
          JSONObject item = adapter.items.get(first);
          rail.update(adapter.years, adapter.total, first, item == null ? "" : item.optString("date"));
          rail.setVisibility(View.VISIBLE);
          handler.removeCallbacks(hideRail);
          handler.postDelayed(hideRail, 2200);
        }
      });
    } else rail = null;
    adapter.load(0, true);
  }

  private final Runnable hideRail = new Runnable() {
    @Override public void run() {
      if (rail != null && !rail.dragging()) rail.setVisibility(View.INVISIBLE);
      else if (rail != null) handler.postDelayed(this, 1000);
    }
  };

  private void refreshBrowse() {
    if (grid != null && adapter != null && adapter.requestGeneration == generation
        && grid.getChildCount() > 0) {
      pendingPosition = grid.getFirstVisiblePosition();
      pendingTop = grid.getChildAt(0).getTop() - grid.getPaddingTop();
    }
    showPage(page);
  }

  private void selectionToolbar() {
    if (menuButton == null) return;
    menuButton.setVisibility(selecting ? View.GONE : View.VISIBLE);
    title.setVisibility(selecting ? View.GONE : View.VISIBLE);
    boolean browse = page.endsWith(" / Browse") || page.equals("Photos / Archive");
    uploadButton.setVisibility(!selecting && page.equals("Photos / Browse") ? View.VISIBLE : View.GONE);
    filterButton.setVisibility(!selecting && browse ? View.VISIBLE : View.GONE);
    searchButton.setVisibility(!selecting && browse ? View.VISIBLE : View.GONE);
    for (View view : new View[] {tagButton, collectionButton, selectionCount,
        archiveButton, trashButton, cancelButton}) {
      view.setVisibility(selecting ? View.VISIBLE : View.GONE);
      view.setEnabled(!selectionBusy);
    }
    selectionCount.setText(String.valueOf(selected.size()));
    tagButton.setEnabled(!selectionBusy && !selected.isEmpty());
    collectionButton.setEnabled(!selectionBusy && !selected.isEmpty());
    archiveButton.setEnabled(!selectionBusy && !selected.isEmpty());
    trashButton.setEnabled(!selectionBusy && !selected.isEmpty());
  }

  private void cancelSelection() {
    handler.removeCallbacks(beginRange);
    handler.removeCallbacks(autoScroll);
    rangeDragging = false;
    selecting = false;
    selectionBusy = false;
    selected.clear();
    selectionToolbar();
    if (adapter != null) adapter.notifyDataSetChanged();
  }

  @Override
  public void onBackPressed() {
    if (selecting && !selectionBusy) cancelSelection();
    else if (!selectionBusy) super.onBackPressed();
  }

  private boolean selectionTouch(MotionEvent event) {
    if (selectionBusy) return true;
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        downX = touchX = event.getX();
        downY = touchY = event.getY();
        touchStart = grid.pointToPosition((int) touchX, (int) touchY);
        rangeEnd = touchStart;
        if (touchStart >= 0 && adapter.items.containsKey(touchStart))
          handler.postDelayed(beginRange, ViewConfiguration.getLongPressTimeout());
        return false;
      case MotionEvent.ACTION_MOVE:
        touchX = event.getX();
        touchY = event.getY();
        if (rangeDragging) {
          updateRangeEnd();
          handler.removeCallbacks(autoScroll);
          handler.post(autoScroll);
          return true;
        }
        float slop = ViewConfiguration.get(this).getScaledTouchSlop();
        if (Math.abs(touchX - downX) > slop || Math.abs(touchY - downY) > slop)
          handler.removeCallbacks(beginRange);
        return false;
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        handler.removeCallbacks(beginRange);
        handler.removeCallbacks(autoScroll);
        if (rangeDragging) {
          rangeDragging = false;
          if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            touchX = event.getX();
            touchY = event.getY();
            updateRangeEnd();
            if (!rangeNewSelection || rangeEnd != touchStart) finishRange();
          }
          return true;
        }
        return false;
      default:
        return rangeDragging;
    }
  }

  private final Runnable beginRange = () -> {
    if (grid == null || adapter == null || touchStart < 0 || selectionBusy) return;
    JSONObject item = adapter.items.get(touchStart);
    if (item == null) return;
    rangeNewSelection = !selecting;
    if (rangeNewSelection) {
      selecting = true;
      selected.add(item.optString("id"));
      selectionToolbar();
      adapter.notifyDataSetChanged();
    }
    rangeDragging = true;
    grid.getParent().requestDisallowInterceptTouchEvent(true);
    long now = android.os.SystemClock.uptimeMillis();
    MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, touchX, touchY, 0);
    grid.onTouchEvent(cancel);
    cancel.recycle();
  };

  private void updateRangeEnd() {
    if (grid == null || grid.getWidth() == 0 || grid.getHeight() == 0) return;
    int x = Math.max(0, Math.min(grid.getWidth() - 1, (int) touchX));
    int y = Math.max(0, Math.min(grid.getHeight() - 1, (int) touchY));
    int position = grid.pointToPosition(x, y);
    if (position >= 0) rangeEnd = position;
    else if (touchY < dp(56)) rangeEnd = grid.getFirstVisiblePosition();
    else if (touchY > grid.getHeight() - dp(56))
      rangeEnd = Math.min(adapter.total - 1, grid.getLastVisiblePosition());
  }

  private final Runnable autoScroll = new Runnable() {
    @Override public void run() {
      if (!rangeDragging || grid == null) return;
      int edge = dp(64);
      int speed = 0;
      if (touchY < edge) speed = -Math.max(1, (int) ((edge - touchY) / 4));
      else if (touchY > grid.getHeight() - edge)
        speed = Math.max(1, (int) ((touchY - grid.getHeight() + edge) / 4));
      if (speed != 0) {
        grid.scrollListBy(Math.max(-dp(24), Math.min(dp(24), speed)));
        updateRangeEnd();
        handler.postDelayed(this, 16);
      }
    }
  };

  private void finishRange() {
    if (rangeEnd < 0 || adapter == null) return;
    int first = Math.min(touchStart, rangeEnd), last = Math.max(touchStart, rangeEnd);
    int expectedGeneration = generation;
    int expectedTotal = adapter.total;
    boolean add = rangeNewSelection;
    Map<Integer, JSONObject> snapshot = new HashMap<>(adapter.items);
    Map<Integer, JSONObject> arguments = new HashMap<>();
    for (int position = first; position <= last; position++) {
      if (!snapshot.containsKey(position)) {
        int offset = position / 30 * 30;
        arguments.put(offset, browseArguments(offset, false));
      }
    }
    selectionBusy = true;
    selectionToolbar();
    session.run(() -> {
      for (Map.Entry<Integer, JSONObject> request : arguments.entrySet()) {
        JSONObject result = session.call("browse", request.getValue());
        if (result.optInt("total", -1) != expectedTotal)
          throw new java.io.IOException("Browse results changed. Try the selection again.");
        JSONArray entries = result.optJSONArray("items");
        if (entries == null) throw new java.io.IOException("Could not load the selection.");
        for (int i = 0; i < entries.length(); i++) {
          JSONObject item = entries.optJSONObject(i);
          int position = request.getKey() + i;
          JSONObject known = snapshot.get(position);
          if (known != null && item != null && !known.optString("id").equals(item.optString("id")))
            throw new java.io.IOException("Browse results changed. Try the selection again.");
          if (item != null) snapshot.put(position, item);
        }
      }
      List<String> ids = new ArrayList<>();
      for (int position = first; position <= last; position++) {
        JSONObject item = snapshot.get(position);
        if (item == null || item.optString("id").isEmpty())
          throw new java.io.IOException("Could not load the selection.");
        ids.add(item.optString("id"));
      }
      return ids;
    }, ids -> {
      if (generation != expectedGeneration || !selecting) return;
      selectionBusy = false;
      adapter.items.putAll(snapshot);
      if (add) selected.addAll(ids);
      else BrowseSelection.applyRange(selected, ids);
      selectionToolbar();
      adapter.notifyDataSetChanged();
    }, error -> {
      if (generation != expectedGeneration || !selecting) return;
      selectionBusy = false;
      selectionToolbar();
      session.reportFailure(error);
    });
  }

  private void tagSelection() {
    EditText input = new EditText(this);
    input.setSingleLine(true);
    new AlertDialog.Builder(this).setTitle("Tags (comma separated)").setView(input)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Add", (dialog, which) -> {
          String tags = input.getText().toString().trim();
          if (!tags.isEmpty()) applySelection("tag", tags);
        }).show();
  }

  private void chooseSelectionCollection(boolean archive) {
    int expectedGeneration = generation;
    String itemKind = kind;
    selectionBusy = true;
    selectionToolbar();
    session.run(() -> session.call("collections", ArchiveSession.args(
        "item_kind", itemKind, "include_nsfw", session.nsfw())), result -> {
          if (generation != expectedGeneration || !selecting) return;
          selectionBusy = false;
          selectionToolbar();
          JSONArray entries = result.optJSONArray("collections");
          List<JSONObject> choices = new ArrayList<>();
          if (entries != null) for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            if (archive && "archive".equals(entry.optString("system_role"))) {
              applySelection("collection-change", entry.optString("id"));
              return;
            }
            if (!archive) choices.add(entry);
          }
          if (choices.isEmpty()) {
            Toast.makeText(this, archive ? "Archive is unavailable for these items."
                : "No collections available.", Toast.LENGTH_LONG).show();
            return;
          }
          String[] names = new String[choices.size()];
          for (int i = 0; i < names.length; i++) names[i] = choices.get(i).optString("name");
          new AlertDialog.Builder(this).setTitle("Add to collection")
              .setItems(names, (dialog, which) ->
                  applySelection("collection-change", choices.get(which).optString("id")))
              .setNegativeButton("Cancel", null).show();
        }, error -> {
          if (generation != expectedGeneration || !selecting) return;
          selectionBusy = false;
          selectionToolbar();
          session.reportFailure(error);
        });
  }

  private void confirmTrashSelection() {
    new AlertDialog.Builder(this).setMessage("Move " + selected.size() + " selected items to Trash?")
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Move", (dialog, which) -> applySelection("item-trash", ""))
        .show();
  }

  private void applySelection(String operation, String value) {
    int expectedGeneration = generation;
    String itemKind = kind;
    boolean includeNsfw = session.nsfw();
    List<String> ids = new ArrayList<>(selected);
    selectionBusy = true;
    selectionToolbar();
    session.run(() -> {
      List<String> succeeded = new ArrayList<>();
      int ambiguous = 0;
      int blocked = 0;
      for (String id : ids) {
        try {
          JSONObject arguments = "tag".equals(operation)
              ? ArchiveSession.args("item_id", id, "tag_name", value, "include_nsfw", includeNsfw)
              : "collection-change".equals(operation)
                  ? ArchiveSession.args("item_id", id, "collection_id", value, "add", true,
                      "include_nsfw", includeNsfw, "item_kind", itemKind)
                  : ArchiveSession.args("item_id", id, "include_nsfw", includeNsfw);
          JSONObject result = session.call(operation, arguments);
          if (result.optBoolean("found")) {
            succeeded.add(id);
            JSONArray unresolved = result.optJSONArray("ambiguous");
            if (unresolved != null && unresolved.length() > 0) ambiguous++;
            JSONArray rejected = result.optJSONArray("blocked");
            if (rejected != null && rejected.length() > 0) blocked++;
          }
        } catch (Exception ignored) {
          if (Thread.currentThread().isInterrupted()) break;
        }
      }
      return new BulkResult(succeeded, ambiguous, blocked);
    }, result -> {
      if (generation != expectedGeneration || !selecting) return;
      selectionBusy = false;
      selected.removeAll(result.succeeded);
      int failures = ids.size() - result.succeeded.size();
      String message = result.succeeded.size() + " of " + ids.size() + " items updated.";
      if (failures > 0) message += " " + failures + " could not be updated and remain selected.";
      if (result.ambiguous > 0) message += " Resolve ambiguous tags in Tag Review.";
      if (result.blocked > 0) message += " Some tags were blocked.";
      Toast.makeText(this, message, Toast.LENGTH_LONG).show();
      if (failures == 0) refreshBrowse();
      else if (!result.succeeded.isEmpty()) {
        Set<String> failed = new HashSet<>(selected);
        refreshBrowse();
        selected.addAll(failed);
        selecting = true;
        selectionToolbar();
      } else {
        selectionToolbar();
        adapter.notifyDataSetChanged();
      }
    });
  }

  private static final class BulkResult {
    final List<String> succeeded;
    final int ambiguous;
    final int blocked;
    BulkResult(List<String> succeeded, int ambiguous, int blocked) {
      this.succeeded = succeeded;
      this.ambiguous = ambiguous;
      this.blocked = blocked;
    }
  }

  private final class BrowseAdapter extends BaseAdapter {
    final Map<Integer, JSONObject> items = new HashMap<>();
    final Set<Integer> pending = new HashSet<>();
    final Map<Integer, Integer> failures = new HashMap<>();
    final Map<Integer, Long> retryAfter = new HashMap<>();
    final Map<Integer, Boolean> retryFirst = new HashMap<>();
    final int requestGeneration;
    JSONArray years = new JSONArray();
    int total;

    BrowseAdapter(int requestGeneration) {
      this.requestGeneration = requestGeneration;
    }

    void load(int offset, boolean first) {
      if (!session.foreground() || android.os.SystemClock.elapsedRealtime()
          < retryAfter.getOrDefault(offset, 0L)) return;
      if (!pending.add(offset)) return;
      Runnable fetch = () -> {
        if (generation != requestGeneration || (!first &&
            Math.abs(grid.getFirstVisiblePosition() - offset) > grid.getChildCount() + 90)) {
          pending.remove(offset);
          return;
        }
        JSONObject arguments = browseArguments(offset, first && "media".equals(kind));
        session.run(() -> session.call("browse", arguments), result -> {
        if (generation != requestGeneration) return;
        pending.remove(offset);
        failures.remove(offset);
        retryAfter.remove(offset);
        retryFirst.remove(offset);
        if (first && "media".equals(kind) && !result.has("timeline")) {
          new AlertDialog.Builder(MainActivity.this).setMessage(
              "Update the CyLibrarian server to use native browsing and date filters.")
              .setPositiveButton("OK", null).show();
          return;
        }
        total = result.optInt("total", 0);
        browseStatus.setText("No items found.");
        if (first) years = result.optJSONArray("timeline");
        JSONArray page = result.optJSONArray("items");
        if (page != null) for (int i = 0; i < page.length(); i++) {
          JSONObject item = page.optJSONObject(i);
          if (item != null) items.put(offset + i, item);
        }
        notifyDataSetChanged();
        if (first && pendingPosition >= 0) {
          int position = Math.min(pendingPosition, Math.max(0, total - 1));
          if (total > 0) grid.setSelectionFromTop(position, pendingTop);
          pendingPosition = -1;
        }
        }, error -> {
          if (generation != requestGeneration) return;
          pending.remove(offset);
          browseStatus.setText(ArchiveSession.errorMessage(error));
          if (!first) session.reportFailure(error);
          int count = failures.getOrDefault(offset, 0) + 1;
          failures.put(offset, count);
          long delay = Math.min(30_000L, 2_000L << Math.min(count - 1, 4));
          retryAfter.put(offset, android.os.SystemClock.elapsedRealtime() + delay);
          if (ArchiveSession.connectionFailure(error)) {
            retryFirst.put(offset, first);
            handler.postDelayed(() -> {
              if (generation == requestGeneration) load(offset, first);
            }, delay);
          } else retryFirst.remove(offset);
        });
      };
      if (first) fetch.run();
      else handler.postDelayed(fetch, 120);
    }

    void resumeRetries() {
      long now = android.os.SystemClock.elapsedRealtime();
      for (Map.Entry<Integer, Boolean> retry : new HashMap<>(retryFirst).entrySet()) {
        int offset = retry.getKey();
        boolean first = retry.getValue();
        long delay = Math.max(0, retryAfter.getOrDefault(offset, 0L) - now);
        handler.postDelayed(() -> {
          if (generation == requestGeneration) load(offset, first);
        }, delay);
      }
    }

    @Override public int getCount() { return total; }
    @Override public Object getItem(int position) { return items.get(position); }
    @Override public long getItemId(int position) { return position; }

    @Override
    public View getView(int position, View recycled, ViewGroup parent) {
      JSONObject item = items.get(position);
      if (item == null) load(position / 30 * 30, false);
      FrameLayout cell = recycled instanceof FrameLayout ? (FrameLayout) recycled : new FrameLayout(MainActivity.this);
      cell.removeAllViews();
      int size = (getResources().getDisplayMetrics().widthPixels - dp(4)) / 3;
      cell.setLayoutParams(new AbsListView.LayoutParams(-1, size));
      cell.setBackgroundColor(0xff393c40);
      if (item != null) {
        if ("media".equals(kind)) {
          ImageView image = new ImageView(MainActivity.this);
          image.setScaleType(ImageView.ScaleType.CENTER_CROP);
          image.setContentDescription(item.optString("name", "Photo"));
          cell.addView(image, new FrameLayout.LayoutParams(-1, -1));
          session.preview(image, item.optString("id"), false);
        } else {
          TextView label = new TextView(MainActivity.this);
          label.setTextColor(Color.WHITE);
          label.setPadding(dp(8), dp(8), dp(8), dp(8));
          label.setGravity(Gravity.CENTER);
          label.setText(item.optString("text_title", item.optString("name")));
          cell.addView(label, new FrameLayout.LayoutParams(-1, -1));
        }
        if (selected.contains(item.optString("id"))) {
          View overlay = new View(MainActivity.this);
          overlay.setBackgroundColor(0x665b9cf5);
          cell.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
          TextView check = new TextView(MainActivity.this);
          check.setText("\u2713");
          check.setTextColor(Color.WHITE);
          check.setTextSize(22);
          check.setGravity(Gravity.CENTER);
          check.setBackgroundColor(0xff285da0);
          cell.addView(check, new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.TOP | Gravity.END));
        }
      }
      return cell;
    }
  }

  private void search() {
    EditText input = new EditText(this);
    input.setSingleLine(true);
    input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
    input.setHint("Search " + ("text".equals(kind) ? "texts" : "photos"));
    input.setText(query);
    new AlertDialog.Builder(this).setTitle("Search").setView(input)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Search", (dialog, which) -> {
          query = input.getText().toString().trim();
          showPage(page);
        }).show();
  }

  private EditText filterInput(LinearLayout parent, String hint, String value) {
    EditText input = new EditText(this);
    input.setSingleLine(true);
    input.setHint(hint);
    input.setText(value);
    input.setInputType(InputType.TYPE_CLASS_TEXT);
    parent.addView(input);
    return input;
  }

  private void filters() {
    LinearLayout form = new LinearLayout(this);
    form.setPadding(dp(20), 0, dp(20), 0);
    form.setOrientation(LinearLayout.VERTICAL);
    EditText start = filterInput(form, "Start date (YYYY-MM-DD)", from);
    EditText end = filterInput(form, "End date (YYYY-MM-DD)", to);
    EditText yes = filterInput(form, "Include all tags (comma separated)", included);
    EditText no = filterInput(form, "Exclude tags (comma separated)", excluded);
    EditText people = filterInput(form, "Contributors (comma separated)", contributors);
    CheckBox suggested = new CheckBox(this);
    suggested.setText("Suggested deletions only");
    suggested.setChecked(suggestedOnly);
    form.addView(suggested);
    ScrollView scroll = new ScrollView(this);
    scroll.addView(form);
    new AlertDialog.Builder(this).setTitle("Filters").setView(scroll)
        .setNeutralButton("Clear", (d, w) -> {
          from = to = included = excluded = contributors = "";
          suggestedOnly = false;
          collection = null;
          showPage(page);
        })
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Apply", (d, w) -> {
          from = start.getText().toString().trim();
          to = end.getText().toString().trim();
          included = yes.getText().toString().trim();
          excluded = no.getText().toString().trim();
          contributors = people.getText().toString().trim();
          suggestedOnly = suggested.isChecked();
          showPage(page);
        }).show();
  }
}
