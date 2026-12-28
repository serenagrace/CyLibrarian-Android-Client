package io.serenegrace.cylibrarian;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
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
  private static final int BROWSE_COLUMNS = 3;
  private ArchiveSession session;
  private FrameLayout root, content;
  private LinearLayout drawer, toolbar, searchBar;
  private ImageButton searchButton, filterButton, uploadButton, menuButton;
  private ImageButton clearSearch;
  private EditText searchInput;
  private ImageButton tagButton, collectionButton, archiveButton, trashButton, cancelButton;
  private TextView title, selectionCount;
  private GridView grid;
  private TextView browseStatus;
  private ProgressBar browseSpinner;
  private ProgressBar pullSpinner;
  private TimelineRail rail;
  private BrowseAdapter adapter;
  private String page = "Photos / Browse";
  private String kind = "media";
  private String query = "", from = "", to = "", included = "", excluded = "";
  private ArrayList<String> contributors = new ArrayList<>();
  private String defaultContributor;
  private boolean contributorDefault = true;
  private String collection;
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
  private boolean pullCandidate;
  private float drawerDownX, drawerDownY;
  private boolean drawerSwipeConsumed;
  private boolean backToSidebar;
  private int topInset, bottomInset;
  private boolean searchOpen, searchScrollActive, searchScrollAdjusting;
  private int searchLastFirst = -1, searchLastTop;
  private int searchScrollDistance;
  private final ArrayList<LinearLayout> drawerSections = new ArrayList<>();
  private final ArrayList<TextView> drawerHeaders = new ArrayList<>();

  @Override
  public void onCreate(Bundle state) {
    Settings settings = new Settings(this);
    theme = settings.prefs.getString("theme", "system");
    accent = settings.prefs.getString("accent", "canalave");
    applyTheme(theme);
    Appearance.applyAccent(this);
    super.onCreate(state);
    getWindow().setWindowAnimations(R.style.CanalaveTransitions);
    session = new ArchiveSession(this);
    settingsRevision = settings.prefs.getLong("revision", 0);
    defaultContributor = settings.prefs.getString("contributor", "").trim();
    useDefaultContributor();
    nsfw = session.nsfw();
    root = new FrameLayout(this);
    View statusBackground = Appearance.addToolbarStatusBar(this, root);
    LinearLayout shell = new LinearLayout(this);
    shell.setOrientation(LinearLayout.VERTICAL);
    shell.setOnApplyWindowInsetsListener((v, insets) -> {
      v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
          insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
      topInset = insets.getSystemWindowInsetTop();
      bottomInset = insets.getSystemWindowInsetBottom();
      Appearance.setStatusBarHeight(statusBackground, topInset);
      if (drawer != null) updateDrawerInsets();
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
    uploadButton = icon(R.drawable.ic_upload_add, "Upload photos and videos");
    uploadButton.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Add photos and videos")
        .setItems(new String[] {"From device", "By URL"}, (dialog, choice) -> {
          if (choice == 0) {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            picker.addCategory(Intent.CATEGORY_OPENABLE);
            picker.setType("*/*");
            picker.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"image/*", "video/*"});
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
    searchBar = new LinearLayout(this);
    searchBar.setGravity(Gravity.CENTER_VERTICAL);
    searchBar.setPadding(dp(12), 0, dp(4), 0);
    searchInput = new EditText(this);
    searchInput.setSingleLine(true);
    searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
    searchInput.setHint("Search");
    searchInput.setOnEditorActionListener((view, action, event) -> {
      if (action == EditorInfo.IME_ACTION_SEARCH
          || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
        if (event == null || event.getAction() == KeyEvent.ACTION_UP) submitSearch();
        return true;
      }
      return false;
    });
    searchBar.addView(searchInput, new LinearLayout.LayoutParams(0, dp(52), 1));
    clearSearch = icon(R.drawable.ic_cancel, "Clear and close search");
    clearSearch.setImageTintList(ColorStateList.valueOf(searchInput.getCurrentTextColor()));
    clearSearch.setOnClickListener(v -> closeSearch(true));
    searchBar.addView(clearSearch);
    searchBar.setVisibility(View.GONE);
    shell.addView(searchBar, new LinearLayout.LayoutParams(-1, dp(52)));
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
      Object savedContributors = state.get("contributors");
      if (savedContributors instanceof ArrayList) {
        ArrayList<String> saved = state.getStringArrayList("contributors");
        if (saved != null) contributors = saved;
      } else if (savedContributors instanceof String) {
        contributors.clear();
        for (String value : ((String) savedContributors).split(","))
          if (!value.trim().isEmpty()) contributors.add(value.trim());
      }
      contributorDefault = state.getBoolean("contributor_default", false);
      searchOpen = state.getBoolean("search_open", false);
      collection = state.getString("collection");
      pendingPosition = state.getInt("browse_position", -1);
      pendingTop = state.getInt("browse_top", 0);
    }
    showPage(page);
    if ((state != null && state.getBoolean("navigation_open"))
        || (state == null && getIntent().getBooleanExtra("show_navigation", false))) {
      toggleDrawer();
      backToSidebar = state == null ? getIntent().getBooleanExtra("back_to_sidebar", false)
          : state.getBoolean("back_to_sidebar", false);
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
    state.putStringArrayList("contributors", new ArrayList<>(contributors));
    state.putBoolean("contributor_default", contributorDefault);
    state.putBoolean("search_open", searchOpen);
    state.putString("collection", collection);
    state.putBoolean("navigation_open", drawer != null);
    state.putBoolean("back_to_sidebar", backToSidebar);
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
      String currentContributor = settings.prefs.getString("contributor", "").trim();
      if (!currentContributor.equals(defaultContributor)) {
        defaultContributor = currentContributor;
        if (contributorDefault && page.startsWith("Photos")) useDefaultContributor();
      }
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
    if (requestCode == 3) {
      if (drawer == null) toggleDrawer();
      backToSidebar = true;
    }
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
    backToSidebar = false;
    if (drawer != null) {
      closeDrawer();
      return;
    }

    drawer = new LinearLayout(this);
    drawerSections.clear();
    drawerHeaders.clear();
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
    section(options, "Photos", new String[] {"Browse", "Collections", "Contributors", "Tags", "Faces", "Archive", "Trash"});
    section(options, "Text", new String[] {"Browse", "Trash"});
    section(options, "Review", new String[] {"Pending", "Tag Review", "Face Review", "Suggested Deletions"});
    bottomNav(drawer, "Ingest", R.drawable.ic_ingest);
    bottomNav(drawer, "Settings", R.drawable.ic_settings);
    FrameLayout.LayoutParams params =
        new FrameLayout.LayoutParams(dp(280), -1, Gravity.TOP | Gravity.START);
    params.topMargin = dp(56) + topInset;
    root.addView(drawer, params);
    updateDrawerInsets();
    drawer.setTranslationX(-dp(280));
    drawer.animate().translationX(0).setDuration(200).start();
  }

  private void closeDrawer() {
    LinearLayout closing = drawer;
    drawer = null;
    closing.animate().cancel();
    closing.animate().translationX(-dp(280)).setDuration(200)
        .withEndAction(() -> root.removeView(closing)).start();
  }

  private void updateDrawerInsets() {
    FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) drawer.getLayoutParams();
    params.topMargin = dp(56) + topInset;
    drawer.setLayoutParams(params);
    drawer.setPadding(0, 0, 0, bottomInset);
  }

  @Override
  public boolean dispatchTouchEvent(MotionEvent event) {
    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
      drawerSwipeConsumed = false;
      drawerDownX = event.getX();
      drawerDownY = event.getY();
    } else if (drawerSwipeConsumed) {
      if (drawer == null) {
        drawerSwipeConsumed = false;
      } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
        drawer.setTranslationX(Math.max(-dp(280), Math.min(0, event.getX() - drawerDownX)));
      } else if (event.getActionMasked() == MotionEvent.ACTION_UP
          || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
        boolean close = event.getActionMasked() == MotionEvent.ACTION_UP
            && drawer.getTranslationX() < -dp(140);
        drawerSwipeConsumed = false;
        if (close) closeDrawer();
        else drawer.animate().translationX(0).setDuration(200).start();
      }
      return true;
    } else if (drawer != null && event.getActionMasked() == MotionEvent.ACTION_MOVE
        && event.getPointerCount() == 1) {
      float dx = event.getX() - drawerDownX, dy = event.getY() - drawerDownY;
      if (dx < -ViewConfiguration.get(this).getScaledTouchSlop() && Math.abs(dx) > Math.abs(dy)) {
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
        drawer.animate().cancel();
        drawer.setTranslationX(Math.max(-dp(280), dx));
        drawerSwipeConsumed = true;
        return true;
      }
    }
    return super.dispatchTouchEvent(event);
  }

  private void section(LinearLayout parent, String name, String[] children) {
    LinearLayout nested = new LinearLayout(this);
    nested.setOrientation(LinearLayout.VERTICAL);
    String label = "Photos".equals(name) ? "Media" : name;
    TextView header = nav(parent, label, null, false);
    header.setTypeface(Typeface.DEFAULT_BOLD);
    header.setCompoundDrawablePadding(dp(8));
    drawerSections.add(nested);
    drawerHeaders.add(header);
    header.setOnClickListener(v -> {
      boolean show = nested.getVisibility() != View.VISIBLE;
      for (int i = 0; i < drawerSections.size(); i++)
        setDrawerSection(i, show && drawerSections.get(i) == nested);
    });
    for (String child : children) nav(nested, child, name + " / " + child, true);
    setDrawerSection(drawerSections.size() - 1, page.startsWith(name + " / "));
    parent.addView(nested);
  }

  private void setDrawerSection(int index, boolean expanded) {
    drawerSections.get(index).setVisibility(expanded ? View.VISIBLE : View.GONE);
    TextView header = drawerHeaders.get(index);
    header.setCompoundDrawablesWithIntrinsicBounds(
        expanded ? R.drawable.ic_chevron_down : R.drawable.ic_chevron_right, 0, 0, 0);
    header.setContentDescription(header.getText() + (expanded ? ", expanded" : ", collapsed"));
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
    if (target != null && target.equals(page)) {
      view.setBackgroundColor(Color.argb(55, 80, 150, 180));
      view.setTypeface(Typeface.DEFAULT_BOLD);
      view.setSelected(true);
    }
    parent.addView(view, new LinearLayout.LayoutParams(-1, dp(48)));
    if (target != null) view.setOnClickListener(v -> {
      if ("Settings".equals(target)) startActivityForResult(new Intent(this, SettingsActivity.class), 3);
      else {
        toggleDrawer();
        if (!target.equals(page)) {
          closeSearch(false);
          query = "";
          collection = null;
          from = to = included = excluded = "";
          contributors.clear();
          contributorDefault = true;
          if (target.startsWith("Photos")) useDefaultContributor();
        }
        showPage(target);
      }
    });
    return view;
  }

  void showPage(String next) {
    cancelSelection();
    boolean changingPage = !page.equals(next);
    page = next;
    kind = page.startsWith("Text") ? "text" : "media";
    generation++;
    grid = null;
    adapter = null;
    rail = null;
    content.removeAllViews();
    browseSpinner = null;
    pullSpinner = null;
    if (changingPage) {
      content.animate().cancel();
      content.setTranslationX(Math.max(dp(40), content.getWidth()));
      content.setAlpha(0f);
      content.animate().translationX(0).alpha(1f).setDuration(200).start();
    }
    boolean browse = page.endsWith(" / Browse") || page.equals("Photos / Archive");
    searchInput.setHint("Search " + ("text".equals(kind) ? "texts" : "media"));
    if (!searchInput.getText().toString().equals(query)) searchInput.setText(query);
    clearSearch.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
    searchBar.setVisibility(browse && searchOpen ? View.VISIBLE : View.GONE);
    searchLastFirst = -1;
    searchScrollActive = false;
    searchScrollDistance = 0;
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
    if ("contributor".equals(type)) {
      contributors.clear();
      contributors.add(value);
      contributorDefault = false;
    }
    showPage("Photos / Browse");
  }

  int pageGeneration() {
    return generation;
  }

  boolean currentPage(int expected) {
    return generation == expected;
  }

  void openItem(JSONObject item, String itemKind) {
    openItem(item, itemKind, -1, null);
  }

  private void openItem(JSONObject item, String itemKind, int position, View source) {
    Intent intent = new Intent(this, ItemActivity.class);
    intent.putExtra("id", item.optString("id", item.optString("item_id")));
    intent.putExtra("kind", itemKind);
    intent.putExtra("review_context", page.startsWith("Review / "));
    intent.putExtra("date", displayDate(item));
    if ("media".equals(itemKind) && position >= 0 && adapter != null) {
      JSONArray nearby = new JSONArray();
      int start = Math.max(0, position / 30 * 30 - 30);
      int end = Math.min(adapter.total, start + 90);
      for (int i = start; i < end; i++) {
        JSONObject entry = adapter.items.get(i);
        if (entry != null) nearby.put(ArchiveSession.args("position", i,
            "id", entry.optString("id"), "date", displayDate(entry)));
      }

      intent.putExtra("browse_position", position);
      intent.putExtra("browse_total", adapter.total);
      intent.putExtra("browse_arguments", browseArguments(0, false).toString());
      intent.putExtra("browse_nearby", nearby.toString());
    }
    if (source != null && "media".equals(itemKind)) {
      Bundle animation = ActivityOptions.makeScaleUpAnimation(
          source, 0, 0, source.getWidth(), source.getHeight()).toBundle();
      startActivityForResult(intent, 1, animation);
    } else {
      startActivityForResult(intent, 1);
    }
  }

  static String displayDate(JSONObject item) {
    String source = item.optString("date_source");
    return "file".equals(source) || "ingest".equals(source)
        ? "No Date" : item.optString("date", "");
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
        "include_nsfw", session.nsfw(), "nsfw_only", session.nsfw(), "collection_id", collection,
        "date_from", from.isEmpty() ? null : from, "date_to", to.isEmpty() ? null : to,
        "include_tags", csv(included), "exclude_tags", csv(excluded),
        "contributors", new JSONArray(contributors), "chronological", "media".equals(kind),
        "timeline", timeline);
  }

  private void showBrowse() {
    grid = new GridView(this);
    grid.setNumColumns(BROWSE_COLUMNS);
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
      } else openItem(item, kind, position, view);
    });
    grid.setOnTouchListener((view, event) -> selectionTouch(event));
    content.addView(grid, new FrameLayout.LayoutParams(-1, -1));
    browseStatus = new TextView(this);
    browseStatus.setText("Loading...");
    browseStatus.setGravity(Gravity.CENTER);
    browseStatus.setClickable(true);
    browseStatus.setOnTouchListener((view, event) -> selectionTouch(event));
    content.addView(browseStatus, new FrameLayout.LayoutParams(-1, -1));
    grid.setEmptyView(browseStatus);
    browseSpinner = new ProgressBar(this);
    FrameLayout.LayoutParams spinnerParams = new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER);
    spinnerParams.topMargin = -dp(80);
    content.addView(browseSpinner, spinnerParams);
    pullSpinner = new ProgressBar(this);
    pullSpinner.setVisibility(View.GONE);
    FrameLayout.LayoutParams pullParams = new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
    pullParams.topMargin = dp(12);
    content.addView(pullSpinner, pullParams);
    TextView noDate = new TextView(this);
    if ("media".equals(kind)) {
      noDate.setText("No Date");
      noDate.setTextColor(Color.WHITE);
      noDate.setTypeface(Typeface.DEFAULT_BOLD);
      noDate.setBackgroundColor(0xe820191f);
      noDate.setPadding(dp(12), dp(6), dp(12), dp(6));
      noDate.setVisibility(View.GONE);
      content.addView(noDate, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
      rail = new TimelineRail(this, position -> grid.setSelection(position - position % BROWSE_COLUMNS));
      rail.setVisibility(View.INVISIBLE);
      FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(dp(132), -1, Gravity.END);
      content.addView(rail, params);
    } else rail = null;
    grid.setOnScrollListener(new AbsListView.OnScrollListener() {
      @Override public void onScrollStateChanged(AbsListView view, int state) {
        searchScrollActive = state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE;
        if (!searchScrollActive) searchScrollDistance = 0;
      }
      @Override public void onScroll(AbsListView view, int first, int visible, int total) {
        int top = view.getChildCount() == 0 ? 0 : view.getChildAt(0).getTop();
        updateSearchForScroll(first, top);
        if (rail == null || adapter == null || adapter.total == 0) return;
        if (adapter.years == null || adapter.years.length() == 0) {
          rail.setVisibility(View.INVISIBLE);
          noDate.setVisibility(View.GONE);
          return;
        }
        JSONObject item = adapter.items.get(first);
        rail.update(adapter.years, adapter.total, first, item == null ? "" : displayDate(item));
        int undated = adapter.undatedStart();
        noDate.setVisibility(undated >= 0 && first >= undated ? View.VISIBLE : View.GONE);
        rail.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideRail);
        handler.postDelayed(hideRail, 2200);
      }
    });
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
    if (selectionBusy) return;
    if (selecting) {
      cancelSelection();
    } else if (drawer != null) {
      if (backToSidebar) finish();
      else toggleDrawer();
    } else if ("Photos / Browse".equals(page) || "Text / Browse".equals(page)) {
      finish();
    } else {
      toggleDrawer();
      backToSidebar = true;
    }
  }

  private boolean selectionTouch(MotionEvent event) {
    if (selectionBusy) return true;
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        downX = touchX = event.getX();
        downY = touchY = event.getY();
        pullCandidate = !selecting && !grid.canScrollVertically(-1);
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
        if (pullCandidate && pullSpinner != null)
          pullSpinner.setVisibility(touchY - downY > dp(24)
              && touchY - downY > Math.abs(touchX - downX) * 1.5f ? View.VISIBLE : View.GONE);
        return false;
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        handler.removeCallbacks(beginRange);
        handler.removeCallbacks(autoScroll);
        if (pullSpinner != null) pullSpinner.setVisibility(View.GONE);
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
        if (pullCandidate && event.getActionMasked() == MotionEvent.ACTION_UP
            && event.getY() - downY >= dp(80)
            && event.getY() - downY > Math.abs(event.getX() - downX) * 1.5f) {
          pullCandidate = false;
          MotionEvent cancel = MotionEvent.obtain(event);
          cancel.setAction(MotionEvent.ACTION_CANCEL);
          grid.onTouchEvent(cancel);
          cancel.recycle();
          refreshBrowse();
          return true;
        }
        pullCandidate = false;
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
          if (!tags.isEmpty()) applySelection("tag", tags, false);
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
              applySelection("collection-change", entry.optString("id"), true);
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
                  applySelection("collection-change", choices.get(which).optString("id"),
                      "archive".equals(choices.get(which).optString("system_role"))))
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
        .setPositiveButton("Move", (dialog, which) -> applySelection("item-trash", "", true))
        .show();
  }

  private void applySelection(String operation, String value, boolean removesFromBrowse) {
    int expectedGeneration = generation;
    String itemKind = kind;
    boolean includeNsfw = session.nsfw();
    String excludedFilter = excluded;
    List<String> ids = new ArrayList<>(selected);
    selectionBusy = true;
    selectionToolbar();
    session.run(() -> {
      List<String> succeeded = new ArrayList<>();
      Set<String> displaced = new HashSet<>();
      boolean tagMembershipKnown = true;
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
            if ("tag".equals(operation)) {
              JSONArray applied = result.optJSONArray("applied_tags");
              if (applied == null) tagMembershipKnown = false;
              else {
                if (!includeNsfw && result.optBoolean("marked_nsfw")) displaced.add(id);
                for (String excludedTag : excludedFilter.split(",")) {
                  String canonical = excludedTag.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", "_");
                  for (int i = 0; i < applied.length(); i++)
                    if (canonical.equals(applied.optString(i))) displaced.add(id);
                }
              }
            }
          }
        } catch (Exception ignored) {
          if (Thread.currentThread().isInterrupted()) break;
        }
      }
      return new BulkResult(succeeded, ambiguous, blocked, displaced, tagMembershipKnown);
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
      boolean nsfwTag = "tag".equals(operation) && !includeNsfw
          && java.util.Arrays.stream(value.split(",")).anyMatch(tag -> "nsfw".equalsIgnoreCase(tag.trim()));
      boolean removes = "item-trash".equals(operation) || nsfwTag
          || (removesFromBrowse && collection == null);
      boolean uncertainTag = nsfwTag && (result.ambiguous > 0 || result.blocked > 0);
      boolean stableView = !uncertainTag
          && ((query.isEmpty() && included.isEmpty() && excluded.isEmpty()) || removes);
      boolean knownTagChange = "tag".equals(operation) && result.tagMembershipKnown;
      Set<String> removedIds = knownTagChange ? result.displaced : new HashSet<>(result.succeeded);
      if (knownTagChange) {
        stableView = true;
        removes = !removedIds.isEmpty();
      }
      if (!result.succeeded.isEmpty() && stableView
          && (!removes || adapter.removeItems(removedIds))) {
        selecting = !selected.isEmpty();
        selectionToolbar();
        adapter.notifyDataSetChanged();
      } else if (failures == 0) refreshBrowse();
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
    final Set<String> displaced;
    final boolean tagMembershipKnown;
    BulkResult(List<String> succeeded, int ambiguous, int blocked, Set<String> displaced,
        boolean tagMembershipKnown) {
      this.succeeded = succeeded;
      this.ambiguous = ambiguous;
      this.blocked = blocked;
      this.displaced = displaced;
      this.tagMembershipKnown = tagMembershipKnown;
    }
  }

  static boolean videoCover(JSONObject item) {
    String name = item.isNull("cover_name") ? item.optString("name", "")
        : item.optString("cover_name", "");
    return ItemActivity.isVideo(name);
  }

  private final class BrowseAdapter extends BaseAdapter {
    final Map<Integer, JSONObject> items = new HashMap<>();
    final Set<Integer> pending = new HashSet<>();
    final Map<Integer, Integer> failures = new HashMap<>();
    final Map<Integer, Long> retryAfter = new HashMap<>();
    final Map<Integer, Boolean> retryFirst = new HashMap<>();
    final int requestGeneration;
    int dataRevision;
    JSONArray years = new JSONArray();
    int total;

    BrowseAdapter(int requestGeneration) {
      this.requestGeneration = requestGeneration;
    }

    void load(int offset, boolean first) {
      if (!session.foreground() || android.os.SystemClock.elapsedRealtime()
          < retryAfter.getOrDefault(offset, 0L)) return;
      if (!pending.add(offset)) return;
      int revision = dataRevision;
      Runnable fetch = () -> {
        if (generation != requestGeneration || revision != dataRevision || (!first &&
            Math.abs(grid.getFirstVisiblePosition() - offset) > grid.getChildCount() + 90)) {
          if (revision == dataRevision) pending.remove(offset);
          return;
        }
        JSONObject arguments = browseArguments(offset, first && "media".equals(kind));
        session.run(() -> session.call("browse", arguments), result -> {
        if (generation != requestGeneration || revision != dataRevision) return;
        if (first && browseSpinner != null) browseSpinner.setVisibility(View.GONE);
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
          if (generation != requestGeneration || revision != dataRevision) return;
          if (first && browseSpinner != null) browseSpinner.setVisibility(View.GONE);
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

    boolean removeItems(Set<String> removed) {
      Map<Integer, String> loaded = new HashMap<>();
      List<Integer> positions = new ArrayList<>();
      for (Map.Entry<Integer, JSONObject> entry : items.entrySet()) {
        String id = entry.getValue().optString("id");
        loaded.put(entry.getKey(), id);
        if (removed.contains(id)) positions.add(entry.getKey());
      }
      if (positions.size() != removed.size()) return false;
      int first = grid.getFirstVisiblePosition();
      int anchor = BrowseSelection.anchor(loaded, removed, first, grid.getLastVisiblePosition());
      View anchorView = anchor >= first ? grid.getChildAt(anchor - first) : null;
      int top = anchorView != null ? anchorView.getTop()
          : grid.getChildCount() > 0 ? grid.getChildAt(0).getTop() : 0;
      Map<Integer, JSONObject> retained = new HashMap<>();
      for (Map.Entry<Integer, JSONObject> entry : items.entrySet()) {
        if (removed.contains(entry.getValue().optString("id"))) {
          String date = displayDate(entry.getValue());
          String year = date.equals("No Date") ? date : date.length() >= 4 ? date.substring(0, 4) : "";
          if (years != null) for (int i = 0; i < years.length(); i++) {
            JSONObject group = years.optJSONObject(i);
            if (group != null && year.equals(group.optString("year"))) {
              try { group.put("count", Math.max(0, group.optInt("count") - 1)); }
              catch (org.json.JSONException ignored) {}
              break;
            }
          }
          continue;
        }
        int shift = 0;
        for (int position : positions) if (position < entry.getKey()) shift++;
        retained.put(entry.getKey() - shift, entry.getValue());
      }
      int shift = 0;
      for (int position : positions) if (position < anchor) shift++;
      dataRevision++;
      pending.clear();
      failures.clear();
      retryAfter.clear();
      retryFirst.clear();
      items.clear();
      items.putAll(retained);
      total = Math.max(0, total - positions.size());
      notifyDataSetChanged();
      if (anchor >= 0 && total > 0) grid.setSelectionFromTop(anchor - shift, top);
      return true;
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

    int undatedStart() {
      int offset = 0;
      if (years == null) return -1;
      for (int i = 0; i < years.length(); i++) {
        JSONObject entry = years.optJSONObject(i);
        if (entry == null) continue;
        if ("No Date".equals(entry.optString("year"))) return offset;
        offset += entry.optInt("count");
      }
      return -1;
    }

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
          if (videoCover(item)) {
            ImageView play = new ImageView(MainActivity.this);
            play.setImageResource(R.drawable.ic_video_play);
            play.setContentDescription("Video");
            cell.addView(play, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));
          }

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
        if ("media".equals(kind) && position == undatedStart()) {
          TextView heading = new TextView(MainActivity.this);
          heading.setText("No Date");
          heading.setTextColor(Color.WHITE);
          heading.setTypeface(Typeface.DEFAULT_BOLD);
          heading.setBackgroundColor(0xe820191f);
          heading.setPadding(dp(6), dp(4), dp(6), dp(4));
          cell.addView(heading, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
        }
      }
      return cell;
    }
  }

  private void search() {
    searchOpen = true;
    searchBar.setVisibility(View.VISIBLE);
    searchInput.requestFocus();
    ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
        .showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
  }

  private void submitSearch() {
    query = searchInput.getText().toString().trim();
    searchInput.clearFocus();
    ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
        .hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
    showPage(page);
  }

  private void closeSearch(boolean refresh) {
    boolean hadQuery = !query.isEmpty();
    query = "";
    searchOpen = false;
    searchInput.setText("");
    searchInput.clearFocus();
    ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
        .hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
    searchBar.setVisibility(View.GONE);
    if (refresh && hadQuery && grid != null) showPage(page);
  }

  void updateSearchForScroll(int first, int top) {
    if (searchLastFirst >= 0 && searchScrollActive && !searchScrollAdjusting
        && searchOpen && !query.isEmpty()) {
      int columns = grid.getNumColumns();
      if (columns <= 0) columns = BROWSE_COLUMNS;
      int rowHeight = grid.getChildCount() == 0 ? dp(120)
          : grid.getChildAt(0).getHeight() + grid.getVerticalSpacing();
      if (rowHeight <= 0) rowHeight = dp(120);
      int delta = (first / columns - searchLastFirst / columns) * rowHeight
          + searchLastTop - top;
      searchScrollDistance = Math.max(-dp(48), Math.min(dp(48), searchScrollDistance + delta));
      int visibility = searchScrollDistance >= dp(48) ? View.GONE
          : searchScrollDistance <= -dp(48) ? View.VISIBLE : searchBar.getVisibility();
      if (visibility != searchBar.getVisibility()) {
        searchScrollDistance = 0;
        searchScrollAdjusting = true;
        searchBar.setVisibility(visibility);
        GridView scrollingGrid = grid;
        grid.post(() -> {
          if (grid == scrollingGrid) {
            searchLastFirst = grid.getFirstVisiblePosition();
            searchLastTop = grid.getChildCount() == 0 ? 0 : grid.getChildAt(0).getTop();
          }
          searchScrollAdjusting = false;
        });
      }
    }
    searchLastFirst = first;
    searchLastTop = top;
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
    ArrayList<String> draftContributors = new ArrayList<>(contributors);
    boolean[] contributorChanged = {false};
    Button people = new Button(this);
    people.setCompoundDrawablesWithIntrinsicBounds(0, 0, R.drawable.ic_chevron_down, 0);
    updateContributorLabel(people, draftContributors);
    form.addView(people);
    ScrollView scroll = new ScrollView(this);
    scroll.addView(form);
    AlertDialog filters = new AlertDialog.Builder(this).setTitle("Filters").setView(scroll)
        .setNeutralButton("Clear", (d, w) -> {
          from = to = included = excluded = "";
          contributors.clear();
          contributorDefault = false;
          collection = null;
          showPage(page);
        })
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Apply", (d, w) -> {
          from = start.getText().toString().trim();
          to = end.getText().toString().trim();
          included = yes.getText().toString().trim();
          excluded = no.getText().toString().trim();
          contributors = new ArrayList<>(draftContributors);
          if (contributorChanged[0]) contributorDefault = false;
          showPage(page);
        }).create();
    people.setOnClickListener(v -> {
      people.setEnabled(false);
      int requestGeneration = generation;
      session.run(() -> session.call("contributors", ArchiveSession.args(
          "include_nsfw", session.nsfw(), "nsfw_only", session.nsfw())), result -> {
            if (generation != requestGeneration || !filters.isShowing()) return;
            people.setEnabled(true);
            ArrayList<String> names = new ArrayList<>();
            JSONArray entries = result.optJSONArray("contributors");
            if (entries != null) for (int i = 0; i < entries.length(); i++) {
              String name = entries.optString(i);
              if (!name.isEmpty() && !containsContributor(names, name)) names.add(name);
            }
            for (String name : draftContributors)
              if (!containsContributor(names, name)) names.add(name);
            if (names.isEmpty()) {
              Toast.makeText(this, "No contributors available.", Toast.LENGTH_SHORT).show();
              return;
            }
            boolean[] checked = new boolean[names.size()];
            for (int i = 0; i < names.size(); i++)
              checked[i] = containsContributor(draftContributors, names.get(i));
            new AlertDialog.Builder(this).setTitle("Contributors")
                .setMultiChoiceItems(names.toArray(new String[0]), checked,
                    (dialog, which, selected) -> checked[which] = selected)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Done", (dialog, which) -> {
                  ArrayList<String> choices = new ArrayList<>();
                  for (int i = 0; i < checked.length; i++) if (checked[i]) choices.add(names.get(i));
                  if (!choices.equals(draftContributors)) contributorChanged[0] = true;
                  draftContributors.clear();
                  draftContributors.addAll(choices);
                  updateContributorLabel(people, draftContributors);
                }).show();
          }, error -> {
            if (generation != requestGeneration || !filters.isShowing()) return;
            people.setEnabled(true);
            session.reportFailure(error);
          });
    });
    filters.show();
  }

  private void useDefaultContributor() {
    contributors.clear();
    if (defaultContributor != null && !defaultContributor.isEmpty()) contributors.add(defaultContributor);
    contributorDefault = true;
  }

  private static boolean containsContributor(List<String> names, String name) {
    for (String entry : names) if (entry.equalsIgnoreCase(name)) return true;
    return false;
  }

  private static void updateContributorLabel(Button button, List<String> names) {
    button.setText(names.isEmpty() ? "Contributors: All" : "Contributors: " + String.join(", ", names));
  }
}
