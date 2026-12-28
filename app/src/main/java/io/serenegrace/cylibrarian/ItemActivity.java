package io.serenegrace.cylibrarian;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.res.ColorStateList;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.webkit.MimeTypeMap;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;

public final class ItemActivity extends Activity {
  private ArchiveSession session;
  private String id, kind, date;
  private JSONObject item;
  private JSONArray collections;
  private LinearLayout body, bar, actions;
  private TextView heading;
  private ImageButton star, overflow;
  private ImageView image;
  private VideoView video;
  private boolean favorite, archived;
  private BrowseNavigator navigator;
  private int browsePosition = -1, loadRevision, activeActions;
  private int incomingDirection;
  private boolean navigationPending;

  private JSONObject mutate(String operation, JSONObject arguments) throws Exception {
    runOnUiThread(() -> setResult(RESULT_OK));
    return session.call(operation, arguments);
  }

  @Override
  public void onCreate(Bundle state) {
    setTheme(android.R.style.Theme_Material_NoActionBar);
    Appearance.applyAccent(this);
    super.onCreate(state);
    getWindow().setWindowAnimations(R.style.CanalaveTransitions);
    id = getIntent().getStringExtra("id");
    kind = getIntent().getStringExtra("kind");
    date = getIntent().getStringExtra("date");
    if (state != null) {
      id = state.getString("viewer_id", id);
      date = state.getString("viewer_date", date);
    }
    if (id == null || kind == null) {
      finish();
      return;
    }
    session = new ArchiveSession(this);
    String browseArguments = getIntent().getStringExtra("browse_arguments");
    if ("media".equals(kind) && browseArguments != null) {
      browsePosition = state == null ? getIntent().getIntExtra("browse_position", -1)
          : state.getInt("viewer_position", -1);
      try {
        navigator = new BrowseNavigator(browseArguments, getIntent().getIntExtra("browse_total", 0),
            getIntent().getStringExtra("browse_nearby"));
      } catch (Exception ignored) {
        browsePosition = -1;
      }
    }
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(Color.BLACK);
    root.setOnApplyWindowInsetsListener((v, insets) -> {
      v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
          insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
      return insets;
    });
    bar = new LinearLayout(this);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    root.addView(bar, new LinearLayout.LayoutParams(-1, dp(56)));
    ImageButton back = icon(R.drawable.ic_back, "Back");
    back.setOnClickListener(v -> finish());
    bar.addView(back);
    View spacer = new View(this);
    bar.addView(spacer, new LinearLayout.LayoutParams(dp(48), dp(48)));
    heading = new TextView(this);
    heading.setTextColor(Color.WHITE);
    heading.setGravity(Gravity.CENTER);
    heading.setTextSize(17);
    heading.setText(date == null ? "" : date);
    bar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
    star = icon(R.drawable.ic_star_outline, "Add to favorites");
    star.setOnClickListener(v -> systemChange("favorites", !favorite));
    bar.addView(star);
    overflow = icon(R.drawable.ic_more, "Item options");
    overflow.setOnClickListener(this::menu);
    bar.addView(overflow);
    body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setGravity(Gravity.CENTER);
    root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
    actions = new LinearLayout(this);
    actions.setGravity(Gravity.CENTER);
    root.addView(actions);
    action(actions, "Copy", R.drawable.ic_copy, this::copy);
    action(actions, "Download", R.drawable.ic_download, this::download);
    action(actions, "Add to", R.drawable.ic_add_collection, this::chooseCollections);
    action(actions, "Trash", R.drawable.ic_trash, this::trash);
    if ("text".equals(kind)) {
      actions.getChildAt(0).setVisibility(View.GONE);
      actions.getChildAt(1).setVisibility(View.GONE);
      star.setVisibility(View.INVISIBLE);
    }
    setContentView(root);
    updateActionState();
    load();
  }

  @Override protected void onSaveInstanceState(Bundle state) {
    state.putString("viewer_id", id);
    state.putString("viewer_date", date);
    state.putInt("viewer_position", browsePosition);
    super.onSaveInstanceState(state);
  }

  private int dp(float value) {
    return (int) (getResources().getDisplayMetrics().density * value + .5f);
  }

  private Button flat(String text) {
    Button button = new Button(this);
    button.setText(text);
    button.setAllCaps(false);
    button.setTextColor(Color.WHITE);
    button.setBackgroundColor(Color.TRANSPARENT);
    return button;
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

  private void action(LinearLayout parent, String text, int icon, Runnable click) {
    Button button = flat(text);
    button.setTextSize(12);
    button.setPadding(0, 0, 0, 0);
    button.setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0);
    button.setOnClickListener(v -> click.run());
    parent.addView(button, new LinearLayout.LayoutParams(0, dp(64), 1));
  }

  private void load() {
    String itemId = id;
    int expected = ++loadRevision;
    if (item == null) {
      body.removeAllViews();
      body.addView(new ProgressBar(this), new LinearLayout.LayoutParams(dp(40), dp(40)));
    }
    session.run(() -> {
      JSONObject loaded = session.call("item", ArchiveSession.args("item_id", itemId,
          "include_nsfw", session.nsfw(), "nsfw_only",
          session.nsfw() && !getIntent().getBooleanExtra("review_context", false)));
      if (!loaded.optBoolean("found")) throw new IOException("Item not found.");
      JSONObject groups = session.call("collections", ArchiveSession.args("item_id", itemId,
          "item_kind", kind, "include_nsfw", session.nsfw(), "nsfw_only",
          session.nsfw() && !getIntent().getBooleanExtra("review_context", false)));
      return new JSONObject().put("item", loaded).put("collections", groups.optJSONArray("collections"));
    }, result -> {
      if (expected != loadRevision || !itemId.equals(id)) return;
      item = result.optJSONObject("item");
      collections = result.optJSONArray("collections");
      favorite = hasRole("favorites");
      archived = hasRole("archive");
      star.setImageResource(favorite ? R.drawable.ic_star_filled : R.drawable.ic_star_outline);
      star.setContentDescription(favorite ? "Remove from favorites" : "Add to favorites");
      String shownDate = date == null || date.isEmpty() ? item.optString("date", "") : date;
      heading.setText(shownDate);
      if (video != null) {
        video.stopPlayback();
        video = null;
      }
      body.removeAllViews();
      if ("text".equals(kind)) readText();
      else if (isVideo(item.optString("name", ""))) playVideo();
      else {
        ZoomImageView viewer = new ZoomImageView(this);
        viewer.setSwipeListener(this::navigate);
        image = viewer;
        image.setContentDescription(item.optString("name", "Photo"));
        ProgressBar loading = mediaFrame(viewer);
        viewer.setImageReadyListener(() -> loading.setVisibility(View.GONE));
        session.preview(image, id, false);
        loadFullImage(image, id);
      }
      if (incomingDirection != 0 && body.getChildCount() > 0) {
        View incoming = body.getChildAt(0);
        incoming.setTranslationX(incomingDirection * body.getWidth());
        incoming.animate().translationX(0).setDuration(200).start();
        incomingDirection = 0;
      }
      updateActionState();
    }, error -> {
      if (expected != loadRevision || !itemId.equals(id)) return;
      if (item == null) {
        body.removeAllViews();
        Button retry = flat("Could not load item. Tap to retry.");
        retry.setOnClickListener(v -> load());
        body.addView(retry);
      }
      updateActionState();
      session.reportFailure(error);
    });
  }

  private <T> void runAction(ArchiveSession.Work<T> work, Consumer<T> success) {
    activeActions++;
    updateActionState();
    session.run(work, result -> {
      activeActions--;
      updateActionState();
      success.accept(result);
    }, error -> {
      activeActions--;
      updateActionState();
      session.reportFailure(error);
    });
  }

  private void updateActionState() {
    if (star == null || actions == null) return;
    boolean enabled = item != null && !navigationPending && activeActions == 0;
    star.setEnabled(enabled);
    overflow.setEnabled(enabled);
    for (int i = 0; i < actions.getChildCount(); i++) actions.getChildAt(i).setEnabled(enabled);
  }

  private void navigate(int direction) {
    if (navigator == null || browsePosition < 0 || navigationPending || activeActions > 0) return;
    int currentPosition = browsePosition;
    String currentId = id;
    navigationPending = true;
    updateActionState();
    session.run(() -> navigator.neighbor(session, currentPosition, currentId, direction), next -> {
      navigationPending = false;
      if (next != null) {
        incomingDirection = direction;
        browsePosition = currentPosition + direction;
        id = next.optString("id");
        date = next.optString("date", "");
        item = null;
        collections = null;
        image = null;
        if (video != null) {
          video.stopPlayback();
          video = null;
        }
        heading.setText(date);
        body.removeAllViews();
        load();
      }
      updateActionState();
    }, error -> {
      navigationPending = false;
      updateActionState();
      session.reportFailure(error);
    });
  }

  static boolean isVideo(String name) {
    return name.toLowerCase(Locale.ROOT).matches(".*\\.(mp4|m4v|mov|webm|mkv|avi|mpg|mpeg|3gp|mts|m2ts|wmv)$");
  }

  private ProgressBar mediaFrame(View media) {
    FrameLayout frame = new FrameLayout(this);
    frame.addView(media, new FrameLayout.LayoutParams(-1, -1));
    ProgressBar loading = new ProgressBar(this);
    frame.addView(loading, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
    body.addView(frame, new LinearLayout.LayoutParams(-1, -1));
    return loading;
  }

  private void playVideo() {
    VideoView playerView = new VideoView(this);
    String itemId = id;
    video = playerView;
    MediaController controls = new MediaController(this);
    controls.setAnchorView(playerView);
    playerView.setMediaController(controls);
    playerView.setOnTouchListener(new View.OnTouchListener() {
      float x, y;
      boolean multiTouch, dragging;
      @Override public boolean onTouch(View view, MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
          x = event.getRawX();
          y = event.getRawY();
          multiTouch = false;
          dragging = false;
          view.animate().cancel();
          view.setTranslationX(0);
        } else if (event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
          multiTouch = true;
          dragging = false;
          view.setTranslationX(0);
        } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE && !multiTouch && navigator != null) {
          float dx = event.getRawX() - x, dy = event.getRawY() - y;
          if (dragging || (Math.abs(dx) > ViewConfiguration.get(ItemActivity.this).getScaledTouchSlop()
              && Math.abs(dx) > Math.abs(dy) * 1.5f)) {
            dragging = true;
            view.setTranslationX(dx);
          }
        }
        else if (event.getActionMasked() == MotionEvent.ACTION_UP && !multiTouch) {
          float dx = event.getRawX() - x, dy = event.getRawY() - y;
          view.animate().translationX(0).setDuration(180).start();
          if (navigator != null && Math.abs(dx) >= dp(64) && Math.abs(dx) > Math.abs(dy) * 1.5f) {
            navigate(dx < 0 ? 1 : -1);
            return true;
          }
          if (dragging) return true;
          view.performClick();
          if (controls.isShowing()) controls.hide();
          else controls.show();
        } else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
          view.animate().translationX(0).setDuration(180).start();
        }
        return true;
      }
    });
    ProgressBar loading = mediaFrame(playerView);
    playerView.setOnErrorListener((player, what, extra) -> {
      loading.setVisibility(View.GONE);
      toast("Could not play this video.");
      return true;
    });
    session.run(() -> {
      ArchiveApi api = session.api();
      Map<String, String> headers = api.mediaHeaders();
      return new VideoSource(Uri.parse(api.mediaUrl(itemId, session.nsfw())), headers);
    }, source -> {
      if (video != playerView) return;
      playerView.setOnPreparedListener(player -> {
        loading.setVisibility(View.GONE);
        playerView.start();
      });
      playerView.setVideoURI(source.uri, source.headers);
    });
  }

  private static final class VideoSource {
    final Uri uri;
    final Map<String, String> headers;

    VideoSource(Uri uri, Map<String, String> headers) {
      this.uri = uri;
      this.headers = headers;
    }
  }

  private void loadFullImage(ImageView target, String imageId) {
    session.run(() -> {
      File temporary = File.createTempFile("viewer-", ".image", getCacheDir());
      try {
        try (Response response = session.api().media(imageId, session.nsfw(), false, false);
             InputStream input = response.body().byteStream();
             OutputStream output = new FileOutputStream(temporary)) {
          byte[] buffer = new byte[65536];
          long size = 0;
          int count;
          while ((count = input.read(buffer)) != -1) {
            size += count;
            if (size > 512L * 1024 * 1024) return null;
            output.write(buffer, 0, count);
          }
        }
        return OrientedImage.decode(temporary);
      } finally {
        temporary.delete();
      }
    }, bitmap -> {
      if (bitmap != null && target == image && imageId.equals(id)) {
        target.setTag("full:" + imageId);
        target.setImageBitmap(bitmap);
      }
    }, ignored -> {});
  }

  private boolean hasRole(String role) {
    JSONObject entry = role(role);
    return entry != null && entry.optBoolean("contains_item");
  }

  private JSONObject role(String role) {
    if (collections == null) return null;
    for (int i = 0; i < collections.length(); i++) {
      JSONObject entry = collections.optJSONObject(i);
      if (entry != null && role.equals(entry.optString("system_role"))) return entry;
    }
    return null;
  }

  private void systemChange(String role, boolean add) {
    JSONObject collection = role(role);
    if (collection == null) {
      toast("Update the CyLibrarian server to use this action.");
      return;
    }
    changeCollection(collection, add);
  }

  private void changeCollection(JSONObject collection, boolean add) {
    runAction(() -> mutate("collection-change", ArchiveSession.args(
        "collection_id", collection.optString("id"), "item_id", id, "add", add,
        "include_nsfw", session.nsfw(), "item_kind", kind)), result -> {
          if (!result.optBoolean("found")) toast("Could not change collection.");
          else load();
        });
  }

  private void menu(View anchor) {
    if (item == null) return;
    LinearLayout list = new LinearLayout(this);
    list.setOrientation(LinearLayout.VERTICAL);
    list.setPadding(dp(8), dp(8), dp(8), dp(8));
    PopupWindow popup = new PopupWindow(list, dp(220), -2, true);
    popup.setBackgroundDrawable(new ColorDrawable(0xee252025));
    popup.setOutsideTouchable(true);
    menuItem(list, popup, "Metadata", this::metadata);
    menuItem(list, popup, "Tags", this::tags);
    menuItem(list, popup, "Collections", this::chooseCollections);
    menuItem(list, popup, "Series", this::series);
    if ("media".equals(kind)) {
      menuItem(list, popup, archived ? "Remove from Archive" : "Archive",
          () -> systemChange("archive", !archived));
      menuItem(list, popup, "Copy", this::copy);
      menuItem(list, popup, "Download", this::download);
    }
    popup.showAsDropDown(anchor, -dp(175), 0);
  }

  private void menuItem(LinearLayout list, PopupWindow popup, String name, Runnable action) {
    Button button = flat(name);
    button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    button.setOnClickListener(v -> {
      popup.dismiss();
      action.run();
    });
    list.addView(button, new LinearLayout.LayoutParams(-1, dp(48)));
  }

  private void metadata() {
    StringBuilder content = new StringBuilder(item.optString("name"))
        .append("\nDate: ").append(item.optString("date", "Unknown"))
        .append("\nContributors: ").append(item.optString("contributors", "[]"))
        .append("\nClassification: ").append(item.optString("classification", "unknown"));
    JSONArray metadata = item.optJSONArray("metadata");
    if (metadata != null) for (int i = 0; i < metadata.length(); i++) {
      JSONObject entry = metadata.optJSONObject(i);
      if (entry != null) content.append("\n").append(entry.optString("key"))
          .append(": ").append(entry.optString("value"));
    }
    new AlertDialog.Builder(this).setTitle("Metadata").setMessage(content.toString())
        .setPositiveButton("Close", null).show();
  }

  private void tags() {
    JSONArray tags = item.optJSONArray("tags");
    LinearLayout list = new LinearLayout(this);
    list.setOrientation(LinearLayout.VERTICAL);
    ScrollView scroll = new ScrollView(this);
    scroll.addView(list);
    AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Tags").setView(scroll)
        .setPositiveButton("Close", null).create();
    if ("nsfw".equals(item.optString("classification"))) {
      Button remove = flat("Remove nsfw");
      remove.setOnClickListener(v -> {
        dialog.dismiss();
        runAction(() -> mutate("tag-remove", ArchiveSession.args("item_id", id,
            "tag_name", "nsfw", "include_nsfw", session.nsfw())), result -> load());
      });
      list.addView(remove);
    }
    if (tags != null) for (int i = 0; i < tags.length(); i++) {
      String tag = tags.optString(i);
      if ("nsfw".equals(tag) && "nsfw".equals(item.optString("classification"))) continue;
      Button remove = flat("Remove " + tag);
      remove.setOnClickListener(v -> {
        dialog.dismiss();
        runAction(() -> mutate("tag-remove", ArchiveSession.args("item_id", id,
            "tag_name", tag, "include_nsfw", session.nsfw())), result -> load());
      });
      list.addView(remove);
    }
    Button add = flat("Add tags");
    add.setOnClickListener(v -> {
      dialog.dismiss();
      prompt("Tags (comma separated)", value -> runAction(() -> mutate("tag",
          ArchiveSession.args("item_id", id, "tag_name", value,
              "include_nsfw", session.nsfw())), result -> {
                if (!result.optBoolean("found")) toast("Could not add tags.");
                if (result.optJSONArray("ambiguous") != null
                    && result.optJSONArray("ambiguous").length() > 0) toast("Resolve ambiguous tags in Tag Review.");
                load();
              }));
    });
    list.addView(add);
    dialog.show();
  }

  private interface StringAction { void accept(String value); }

  private void prompt(String title, StringAction action) {
    EditText input = new EditText(this);
    input.setSingleLine(true);
    new AlertDialog.Builder(this).setTitle(title).setView(input).setNegativeButton("Cancel", null)
        .setPositiveButton("Save", (d, w) -> {
          String value = input.getText().toString().trim();
          if (!value.isEmpty()) action.accept(value);
        }).show();
  }

  private void chooseCollections() {
    if (collections == null) return;
    String[] names = new String[collections.length()];
    boolean[] checked = new boolean[collections.length()];
    for (int i = 0; i < names.length; i++) {
      JSONObject entry = collections.optJSONObject(i);
      names[i] = entry == null ? "" : entry.optString("name");
      checked[i] = entry != null && entry.optBoolean("contains_item");
    }
    new AlertDialog.Builder(this).setTitle("Collections")
        .setMultiChoiceItems(names, checked, (dialog, which, selected) ->
            changeCollection(collections.optJSONObject(which), selected))
        .setPositiveButton("Done", null).show();
  }

  private void series() {
    if (item.optBoolean("is_series")) {
      runAction(() -> session.call("series-get", ArchiveSession.args("series_id", id,
          "include_nsfw", session.nsfw())), this::seriesControls);
    } else {
      new AlertDialog.Builder(this).setTitle("Series")
          .setItems(new String[] {"Create series", "Add to series"}, (dialog, which) -> {
            if (which == 0) runAction(() -> mutate("series-create", ArchiveSession.args(
                "item_id", id, "include_nsfw", session.nsfw())), result -> {
                  if (result.optBoolean("found")) {
                    id = result.optString("series_id");
                    load();
                  } else toast("Could not create series.");
                });
            else chooseSeries(0);
          }).show();
    }
  }

  private void chooseSeries(int offset) {
    runAction(() -> session.call("series-list", ArchiveSession.args("offset", offset,
        "item_kind", kind, "include_nsfw", session.nsfw(), "nsfw_only",
        session.nsfw() && !getIntent().getBooleanExtra("review_context", false))), result -> {
          JSONArray entries = result.optJSONArray("items");
          int size = entries == null ? 0 : entries.length();
          String[] names = new String[size + (result.optBoolean("more") ? 1 : 0)];
          for (int i = 0; i < size; i++) names[i] = entries.optJSONObject(i).optString("name");
          if (names.length > size) names[size] = "Next page";
          if (names.length == 0) { toast("No editable series."); return; }
          new AlertDialog.Builder(this).setTitle("Add to series").setItems(names, (d, which) -> {
            if (which == size) chooseSeries(offset + 30);
            else runAction(() -> mutate("series-add", ArchiveSession.args("series_id",
                entries.optJSONObject(which).optString("id"), "item_id", id,
                "include_nsfw", session.nsfw())), response -> {
                  if (response.optBoolean("found")) finish();
                  else toast("Could not add to series.");
                });
          }).setNegativeButton("Cancel", null).show();
        });
  }

  private void seriesControls(JSONObject data) {
    JSONArray pages = data.optJSONArray("pages");
    if (!data.optBoolean("found") || pages == null) { toast("Series not found."); return; }
    String[] names = new String[pages.length() + 2];
    for (int i = 0; i < pages.length(); i++) {
      names[i] = (i + 1) + ". " + pages.optJSONObject(i).optString("name");
    }
    names[pages.length()] = data.optBoolean("complete") ? "Edit series" : "Mark complete";
    names[pages.length() + 1] = "Dissolve series";
    new AlertDialog.Builder(this).setTitle("Series").setItems(names, (dialog, which) -> {
      if (which < pages.length()) {
        JSONObject entry = pages.optJSONObject(which);
        new AlertDialog.Builder(this).setTitle(entry.optString("name"))
            .setItems(new String[] {"Move earlier", "Move later", "Remove page"}, (d, choice) -> {
              if (choice == 2) runAction(() -> mutate("series-remove", ArchiveSession.args(
                  "series_id", id, "item_id", entry.optString("id"),
                  "include_nsfw", session.nsfw())), result -> load());
              else {
                int other = which + (choice == 0 ? -1 : 1);
                if (other < 0 || other >= pages.length()) return;
                JSONArray ids = new JSONArray();
                for (int i = 0; i < pages.length(); i++)
                  ids.put(pages.optJSONObject(i == which ? other : i == other ? which : i).optString("id"));
                runAction(() -> mutate("series-reorder", ArchiveSession.args(
                    "series_id", id, "item_ids", ids, "include_nsfw", session.nsfw())), result -> load());
              }
            }).show();
      } else if (which == pages.length()) {
        runAction(() -> mutate("series-complete", ArchiveSession.args("series_id", id,
            "complete", !data.optBoolean("complete"), "include_nsfw", session.nsfw())), result -> load());
      } else new AlertDialog.Builder(this).setMessage("Dissolve this series? Pages remain.")
          .setNegativeButton("Cancel", null).setPositiveButton("Dissolve", (d, w) ->
              runAction(() -> mutate("series-dissolve", ArchiveSession.args("series_id", id,
                  "confirmed", true, "include_nsfw", session.nsfw())), result -> finish())).show();
    }).setNegativeButton("Close", null).show();
  }

  private void readText() {
    session.run(() -> {
      StringBuilder text = new StringBuilder();
      int offset = 0;
      long revision = -1;
      JSONObject page;
      do {
        page = session.call("text-read", ArchiveSession.args("item_id", id, "page", null,
            "offset", offset, "include_nsfw", session.nsfw()));
        if (!page.optBoolean("found")) throw new IOException("Text not found.");
        long current = page.optLong("revision");
        if (revision >= 0 && current != revision) throw new IOException("Text changed while loading.");
        revision = current;
        text.append(page.optString("content"));
        if (page.isNull("next_offset")) break;
        offset = page.getInt("next_offset");
      } while (true);
      return text.toString();
    }, value -> {
      ScrollView scroll = new ScrollView(this);
      TextView content = new TextView(this);
      content.setTextColor(Color.WHITE);
      content.setTextSize(18);
      content.setPadding(dp(24), dp(24), dp(24), dp(24));
      content.setText(value);
      scroll.addView(content);
      body.addView(scroll);
    });
  }

  private void trash() {
    new AlertDialog.Builder(this).setMessage("Move this item to Trash?")
        .setNegativeButton("Cancel", null).setPositiveButton("Move", (d, w) ->
            runAction(() -> mutate("item-trash", ArchiveSession.args("item_id", id,
                "include_nsfw", session.nsfw())), result -> {
                  if (result.optBoolean("found")) finish();
                  else toast("Cannot move this item; check its collections and series.");
                })).show();
  }

  private void copy() {
    if (item == null) return;
    runAction(() -> {
      String name = item.optString("name", "image.jpg");
      String extension = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase() : "jpg";
      if (!extension.matches("[a-z0-9]{1,10}")) extension = "jpg";
      File file = new File(getCacheDir(), UUID.randomUUID() + "." + extension);
      try (Response response = session.api().media(id, session.nsfw(), false, false);
           InputStream input = response.body().byteStream();
           OutputStream output = new FileOutputStream(file)) {
        transfer(input, output);
      } catch (Exception error) {
        file.delete();
        throw error;
      }
      return Uri.parse("content://" + getPackageName() + ".shared/" + file.getName());
    }, uri -> {
      ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
      clipboard.setPrimaryClip(ClipData.newUri(getContentResolver(), "Canalave image", uri));
      toast("Copied to clipboard.");
    });
  }

  private void download() {
    if (item == null) return;
    if (Build.VERSION.SDK_INT <= 28 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[] {Manifest.permission.WRITE_EXTERNAL_STORAGE}, 2);
      return;
    }
    runAction(() -> {
      String name = item.optString("name", "canalave-image.jpg").replace("/", "_");
      try (Response response = session.api().media(id, session.nsfw(), false, false)) {
        String mime = response.header("Content-Type", "image/jpeg").split(";")[0];
        if ("application/octet-stream".equals(mime)) {
          String extension = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
          String detected = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
          if (detected != null) mime = detected;
        }
        if (!mime.startsWith("image/") && !mime.startsWith("video/"))
          throw new IOException("This file cannot be saved to a photo album.");
        Uri destination = mime.startsWith("video/") ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        if (Build.VERSION.SDK_INT >= 29) {
          values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Canalave");
          values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        } else {
          File album = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Canalave");
          if (!album.isDirectory() && !album.mkdirs()) throw new IOException("Could not create album.");
          values.put(MediaStore.MediaColumns.DATA, new File(album, UUID.randomUUID() + "-" + name).getAbsolutePath());
        }
        Uri uri = getContentResolver().insert(destination, values);
        if (uri == null) throw new IOException("Could not create gallery file.");
        try {
          try (InputStream input = response.body().byteStream();
               OutputStream output = getContentResolver().openOutputStream(uri)) {
            if (output == null) throw new IOException("Could not write gallery file.");
            transfer(input, output);
          }
          if (Build.VERSION.SDK_INT >= 29) {
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(uri, done, null, null);
          }
        } catch (Exception error) {
          getContentResolver().delete(uri, null, null);
          throw error;
        }
      }
      return true;
    }, ignored -> toast("Saved to the Canalave album."));
  }

  private static void transfer(InputStream input, OutputStream output) throws IOException {
    byte[] buffer = new byte[65536];
    int count;
    while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
  }

  @Override
  public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(requestCode, permissions, results);
    if (requestCode == 2 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED)
      download();
    else if (requestCode == 2) toast("Storage permission is required to save to the album.");
  }

  private void toast(String message) {
    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
  }

  @Override protected void onResume() {
    super.onResume();
    if (session != null) session.setForeground(true);
  }

  @Override protected void onPause() {
    if (session != null) session.setForeground(false);
    super.onPause();
  }

  @Override protected void onDestroy() {
    if (video != null) video.stopPlayback();
    if (session != null) session.close();
    super.onDestroy();
  }
}
