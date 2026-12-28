package io.serenegrace.cylibrarian;

import android.app.AlertDialog;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

final class OtherPages {
  private final MainActivity activity;
  private final ArchiveSession session;
  private final int generation;
  private final JSONArray seen = new JSONArray();
  private String page;
  private FrameLayout content;
  private LinearLayout layout;
  private int offset;
  private String faceGroup, mergeSource;
  private final Handler uploadHandler = new Handler(Looper.getMainLooper());
  private Runnable uploadRefresh;
  private Runnable ingestRefresh;
  private int renderRevision;
  private boolean statusPending, inboxPending;
  private ProgressBar pageLoading;
  private int pendingRequests;

  OtherPages(MainActivity activity, ArchiveSession session) {
    this.activity = activity;
    this.session = session;
    generation = activity.pageGeneration();
  }

  void show(String page, FrameLayout content) {
    this.page = page;
    this.content = content;
    render();
  }

  private void render() {
    if (!activity.currentPage(generation)) return;
    renderRevision++;
    if (uploadRefresh != null) uploadHandler.removeCallbacks(uploadRefresh);
    if (ingestRefresh != null) uploadHandler.removeCallbacks(ingestRefresh);
    statusPending = false;
    inboxPending = false;
    content.removeAllViews();
    ScrollView scroll = new ScrollView(activity);
    layout = new LinearLayout(activity);
    layout.setOrientation(LinearLayout.VERTICAL);
    layout.setPadding(activity.dp(16), activity.dp(8), activity.dp(16), activity.dp(16));
    scroll.addView(layout);
    content.addView(scroll);
    pendingRequests = 0;
    pageLoading = new ProgressBar(activity);
    pageLoading.setVisibility(View.GONE);
    content.addView(pageLoading, new FrameLayout.LayoutParams(
        activity.dp(36), activity.dp(36), android.view.Gravity.CENTER));
    switch (page) {
      case "Photos / Collections": collections(); break;
      case "Photos / Contributors": contributors(); break;
      case "Photos / Tags": tags(); break;
      case "Photos / Faces": faces(); break;
      case "Photos / Trash": trash("media"); break;
      case "Text / Trash": trash("text"); break;
      case "Ingest": ingest(); break;
      case "Review / Pending": pending(); break;
      case "Review / Tag Review": review(null); break;
      case "Review / Face Review": faceReview(); break;
      case "Review / Suggested Deletions": deletionReview(); break;
      default: text("Unknown page.");
    }
  }

  private TextView text(String value) {
    TextView view = new TextView(activity);
    view.setText(value);
    view.setTextSize(16);
    view.setPadding(0, activity.dp(8), 0, activity.dp(8));
    layout.addView(view);
    return view;
  }

  private void button(String label, Runnable action) {
    Button view = new Button(activity);
    view.setText(label);
    view.setOnClickListener(v -> action.run());
    layout.addView(view);
  }

  private void request(String operation, JSONObject args, Consumer<JSONObject> success) {
    int revision = renderRevision;
    pendingRequests++;
    pageLoading.setVisibility(View.VISIBLE);
    session.run(() -> session.call(operation, args), result -> {
      if (activity.currentPage(generation) && revision == renderRevision) {
        finishRequest();
        success.accept(result);
      }
    }, error -> {
      if (activity.currentPage(generation) && revision == renderRevision) {
        finishRequest();
        session.reportFailure(error);
      }
    });
  }

  private void finishRequest() {
    pendingRequests--;
    pageLoading.setVisibility(pendingRequests > 0 ? View.VISIBLE : View.GONE);
  }

  private void action(String operation, JSONObject args) {
    request(operation, args, result -> {
      if (result.has("found") && !result.optBoolean("found")) {
        message("The item is no longer available or cannot be changed.");
      }
      render();
    });
  }

  private void message(String value) {
    Toast.makeText(activity, value, Toast.LENGTH_LONG).show();
  }

  private void prompt(String title, String value, Consumer<String> result) {
    EditText input = new EditText(activity);
    input.setSingleLine(true);
    input.setText(value);
    new AlertDialog.Builder(activity).setTitle(title).setView(input)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Save", (d, w) -> {
          String name = input.getText().toString().trim();
          if (!name.isEmpty()) result.accept(name);
        }).show();
  }

  private void pages(boolean more, int step) {
    if (offset > 0) button("Previous", () -> {
      offset = Math.max(0, offset - step);
      render();
    });
    if (more) button("Next", () -> {
      offset += step;
      render();
    });
  }

  private void collections() {
    button("Create collection", () -> prompt("Collection name", "", name ->
        action("collection-create", ArchiveSession.args("name", name, "item_kind", "media"))));
    request("collections", ArchiveSession.args("include_nsfw", session.nsfw(), "nsfw_only", session.nsfw(),
        "item_kind", "media"), result -> {
      JSONArray entries = result.optJSONArray("collections");
      int shown = 0;
      if (entries != null) for (int i = 0; i < entries.length(); i++) {
        JSONObject entry = entries.optJSONObject(i);
        if (entry == null || (session.nsfw() && entry.optInt("item_count") == 0)) continue;
        shown++;
        String id = entry.optString("id");
        String name = entry.optString("name");
        button(name + " (" + entry.optInt("item_count") + ")",
            () -> activity.browseSelection("collection", id));
        if (entry.isNull("system_role")) {
          button("Dissolve " + name, () -> new AlertDialog.Builder(activity)
              .setMessage("Dissolve this collection? Its items will remain in the library.")
              .setNegativeButton("Cancel", null).setPositiveButton("Dissolve", (d, w) ->
                  action("collection-dissolve", ArchiveSession.args("collection_id", id,
                      "confirmed", true, "item_kind", "media"))).show());
        }
      }
      if (shown == 0) text("No collections.");
    });
  }

  private void contributors() {
    request("contributors", ArchiveSession.args("include_nsfw", session.nsfw(),
        "nsfw_only", session.nsfw()), result -> {
      JSONArray entries = result.optJSONArray("contributors");
      if (entries == null || entries.length() == 0) text("No contributors.");
      else for (int i = 0; i < entries.length(); i++) {
        String name = entries.optString(i);
        button(name, () -> activity.browseSelection("contributor", name));
      }
    });
  }

  private void tags() {
    request("tags", ArchiveSession.args("include_nsfw", session.nsfw(),
        "nsfw_only", session.nsfw(), "offset", offset),
        result -> {
          JSONArray entries = result.optJSONArray("tags");
          if (entries == null || entries.length() == 0) text("No tags.");
          else for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            String name = entry.optString("name");
            button(name + " (" + entry.optInt("item_count") + ")",
                () -> activity.browseSelection("tag", name));
          }
          pages(result.optBoolean("more"), 100);
        });
  }

  private void image(String encoded) {
    if (encoded == null || encoded.isEmpty() || "null".equals(encoded)) return;
    try {
      byte[] bytes = Base64.decode(encoded, Base64.DEFAULT);
      ImageView view = new ImageView(activity);
      view.setImageBitmap(BitmapFactory.decodeByteArray(bytes, 0, bytes.length));
      view.setAdjustViewBounds(true);
      layout.addView(view, new LinearLayout.LayoutParams(-1, activity.dp(200)));
    } catch (IllegalArgumentException ignored) {
    }
  }

  private void faces() {
    if (faceGroup != null) button("Back to people", () -> {
      faceGroup = null; offset = 0; render();
    });
    if (mergeSource != null) {
      text("Choose the person to keep.");
      button("Cancel merge", () -> { mergeSource = null; render(); });
    }
    JSONObject arguments = faceGroup == null
        ? ArchiveSession.args("include_nsfw", session.nsfw(), "nsfw_only", session.nsfw(), "offset", offset)
        : ArchiveSession.args("include_nsfw", session.nsfw(), "nsfw_only", session.nsfw(), "offset", offset,
            "person_id", faceGroup);
    request(faceGroup == null ? "face-groups" : "face-gallery", arguments, result -> {
      JSONArray entries = result.optJSONArray("faces");
      if (entries == null || entries.length() == 0) text("No faces.");
      else for (int i = 0; i < entries.length(); i++) {
        JSONObject face = entries.optJSONObject(i);
        if (face == null) continue;
        image(face.optString("preview", ""));
        String personId = face.isNull("person_id") ? "" : face.optString("person_id", "");
        String name = face.isNull("person_name") ? "" : face.optString("person_name", "");
        String label = name.isEmpty()
            ? (personId.isEmpty() ? "Unassigned"
                : "Unnamed person " + personId.substring(0, Math.min(8, personId.length())))
            : name;
        text(label + (faceGroup == null ? " - " + face.optInt("group_count", 1) + " face(s)"
            : " - " + face.optString("name")));
        if (faceGroup == null && !personId.isEmpty()) {
          if (mergeSource != null && !mergeSource.equals(personId)) {
            button("Merge into this person", () -> new AlertDialog.Builder(activity)
                .setMessage("Merge both people across the entire archive, including hidden and trashed photos?")
                .setNegativeButton("Cancel", null).setPositiveButton("Merge", (d, w) -> {
                  String source = mergeSource;
                  request("face-merge", ArchiveSession.args("source_id", source,
                      "target_id", personId, "include_nsfw", session.nsfw()), merged -> {
                    if (!merged.optBoolean("found")) message("A person is no longer available.");
                    mergeSource = null;
                    render();
                  });
                }).show());
          } else if (mergeSource == null) {
            button("View faces", () -> { faceGroup = personId; offset = 0; render(); });
            button("Merge into another person", () -> { mergeSource = personId; offset = 0; render(); });
            button("Name or rename person", () -> prompt("Name this person", name, person ->
                new AlertDialog.Builder(activity)
                    .setMessage("Name this person across the entire archive, including hidden and trashed photos?")
                    .setNegativeButton("Cancel", null).setPositiveButton("Save", (d, w) ->
                        request("face-rename", ArchiveSession.args("person_id", personId,
                            "person_name", person, "include_nsfw", session.nsfw()), renamed -> {
                          if (renamed.optBoolean("conflict"))
                            message("That name exists. Use Merge into another person.");
                          else if (!renamed.optBoolean("found")) message("Person is no longer available.");
                          render();
                        })).show()));
          }
          continue;
        }
        button("View photo", () -> activity.openItem(face, "media"));
        button("Assign person", () -> prompt("Person name", "", person ->
            request("face-assign", ArchiveSession.args("face_id", face.optString("face_id"),
                "person_name", person, "include_nsfw", session.nsfw()), assigned -> {
                  if (!assigned.optBoolean("found")) message("Face is no longer available.");
                  faceGroup = null; offset = 0; render();
                })));
        if (!face.isNull("person_id")) button("Rename person", () ->
            prompt("Rename person throughout the archive", name, person ->
                new AlertDialog.Builder(activity)
                    .setMessage("Rename this person throughout the entire archive?")
                    .setNegativeButton("Cancel", null).setPositiveButton("Rename", (d, w) ->
                        action("face-rename", ArchiveSession.args("person_id",
                            face.optString("person_id"), "person_name", person,
                            "include_nsfw", session.nsfw()))).show()));
        button("Remove face", () -> new AlertDialog.Builder(activity)
            .setMessage("Permanently remove this face record? The photo remains.")
            .setNegativeButton("Cancel", null).setPositiveButton("Remove", (d, w) ->
                action("face-remove", ArchiveSession.args("face_id", face.optString("face_id"),
                    "include_nsfw", session.nsfw()))).show());
      }
      pages(result.optBoolean("more"), 20);
    });
  }

  private void trash(String kind) {
    request("trash", ArchiveSession.args("item_kind", kind, "offset", offset,
        "include_nsfw", session.nsfw(), "nsfw_only", session.nsfw()), result -> {
      JSONArray entries = result.optJSONArray("items");
      if (entries == null || entries.length() == 0) text("Trash is empty.");
      else for (int i = 0; i < entries.length(); i++) {
        JSONObject item = entries.optJSONObject(i);
        if (item == null) continue;
        text(item.optString("name"));
        button("Restore", () -> action("trash-restore",
            ArchiveSession.args("item_id", item.optString("id"),
                "include_nsfw", session.nsfw())));
      }
      pages(result.optBoolean("more"), 30);
    });
  }

  private void pending() {
    request("pending-images", ArchiveSession.args("offset", offset,
        "include_nsfw", session.nsfw()), result -> {
      JSONArray entries = result.optJSONArray("items");
      if (entries == null || entries.length() == 0) text("No images awaiting analysis.");
      else for (int i = 0; i < entries.length(); i++) {
        JSONObject item = entries.optJSONObject(i);
        if (item == null) continue;
        button(item.optString("name"), () -> activity.openItem(item, "media"));
        button("Move to trash", () -> new AlertDialog.Builder(activity)
            .setMessage("Move this pending photo to Trash?")
            .setNegativeButton("Cancel", null).setPositiveButton("Move", (d, w) ->
                action("pending-trash", ArchiveSession.args("item_ids",
                    new JSONArray().put(item.optString("id")), "include_nsfw", session.nsfw())))
            .show());
      }
      pages(result.optBoolean("more"), 30);
    });
  }

  private void ingest() {
    text("Device backup");
    TextView backupStatus = text("");
    TextView backupSchedule = text("");
    ProgressBar backupProgress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
    layout.addView(backupProgress, new LinearLayout.LayoutParams(-1, -2));
    button("Scan now", () -> message(BackupJob.scanNow(activity)
        ? "Scan requested using saved settings."
        : "A scan is running or Android could not schedule it."));
    Settings backupSettings = new Settings(activity);
    TextView uploadLabel = text("Device uploads: idle");
    ProgressBar uploadBar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
    uploadBar.setMax(100);
    layout.addView(uploadBar, new LinearLayout.LayoutParams(-1, -2));
    uploadRefresh = new Runnable() {
      long lastBackupUpdate;
      @Override public void run() {
        if (!activity.currentPage(generation)) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastBackupUpdate == 0 || now - lastBackupUpdate >= 1000) {
          BackupStatus.update(activity, backupSettings, backupStatus, backupSchedule, backupProgress);
          lastBackupUpdate = now;
        }
        long[] upload = UploadProgress.snapshot();
        int percent = upload[1] == 0 ? 0 : (int) Math.min(100, upload[0] * 100 / upload[1]);
        uploadBar.setProgress(percent);
        uploadLabel.setText(upload[2] == 0 ? "Device uploads: idle"
            : "Device uploads: " + percent + "%");
        uploadHandler.postDelayed(this, 250);
      }
    };
    uploadRefresh.run();
    button("Refresh", this::render);
    for (String state : new String[] {"running", "paused", "stopped"}) {
      button(state.equals("running") ? "Resume" : state.equals("paused") ? "Pause" : "Stop",
          () -> action("ingest", ArchiveSession.args("state", state)));
    }
    TextView progressLabel = text("Loading analysis progress...");
    ProgressBar progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
    layout.addView(progress, new LinearLayout.LayoutParams(-1, -2));
    TextView status = text("Loading ingest status...");
    text("Inbox awaiting approval");
    text("Only approve files after their transfer is complete. Changed files require approval again.");
    LinearLayout inboxLayout = new LinearLayout(activity);
    inboxLayout.setOrientation(LinearLayout.VERTICAL);
    layout.addView(inboxLayout);
    button("Retry failed job", () -> prompt("Failed job ID", "", id ->
        request("retry", ArchiveSession.args("job_id", id), result -> {
          message(result.optBoolean("found")
              ? (result.optBoolean("approval_required") ? "Job awaits approval." : "Job queued.")
              : "Failed job not found.");
          render();
        })));
    int revision = renderRevision;
    final String[] inboxSignature = {null};
    ingestRefresh = new Runnable() {
      @Override public void run() {
        if (!activity.currentPage(generation) || revision != renderRevision) return;
        if (session.foreground() && !statusPending) {
          statusPending = true;
          session.run(() -> session.call("status", ArchiveSession.args()), result -> {
            if (!activity.currentPage(generation) || revision != renderRevision) return;
            statusPending = false;
            status.setText(IngestStatus.format(result));
            JSONObject analysis = result.optJSONObject("analysis");
            JSONObject jobs = result.optJSONObject("jobs");
            int done = analysis == null ? 0 : analysis.optInt("complete") + analysis.optInt("skipped");
            int total = done + (analysis == null ? 0 : analysis.optInt("queued"));
            int importing = jobs == null ? 0 : jobs.optInt("queued") + jobs.optInt("processing");
            String state = result.optString("state", "unknown");
            progress.setIndeterminate(importing > 0);
            if (importing > 0) {
              JSONArray recent = result.optJSONArray("recent_jobs");
              String source = "Sources waiting or importing";
              if (recent != null) for (int i = 0; i < recent.length(); i++) {
                JSONObject job = recent.optJSONObject(i);
                if (job != null && "processing".equals(job.optString("status"))) {
                  source = "Current source: " + job.optInt("processed") + " files imported";
                  break;
                }
              }
              progressLabel.setText(source + "; total unknown. Archive analysis: " + done + "/" + total
                  + ("running".equals(state) ? "" : " (" + state + ")") + ".");
            } else {
              progress.setMax(Math.max(1, total));
              progress.setProgress(done);
              progressLabel.setText(total == 0 ? "No files queued (" + state + ")."
                  : "Archive analysis: " + done + "/" + total + " complete"
                      + ("running".equals(state) ? "" : " (" + state + ")") + ".");
            }
          }, error -> {
            if (activity.currentPage(generation) && revision == renderRevision) {
              statusPending = false;
              status.setText(ArchiveSession.errorMessage(error));
              session.reportFailure(error);
            }
          });
        }
        if (session.foreground() && !inboxPending) {
          inboxPending = true;
          session.run(() -> session.call("inbox-pending", ArchiveSession.args()), inbox -> {
            if (!activity.currentPage(generation) || revision != renderRevision) return;
            inboxPending = false;
            String signature = inbox.toString();
            if (signature.equals(inboxSignature[0])) return;
            inboxSignature[0] = signature;
            inboxLayout.removeAllViews();
            JSONArray entries = inbox.optJSONArray("jobs");
            if (entries == null || entries.length() == 0) {
              TextView empty = new TextView(activity);
              empty.setText("No files awaiting approval.");
              inboxLayout.addView(empty);
            } else for (int i = 0; i < entries.length(); i++) {
              JSONObject job = entries.optJSONObject(i);
              if (job == null) continue;
              Button approve = new Button(activity);
              approve.setText("Approve " + job.optString("name") + " ("
                  + IngestStatus.size(job, "size_bytes") + ")");
              approve.setOnClickListener(v -> prompt("Contributor", job.optString("contributor", ""), contributor ->
                  request("inbox-approve", ArchiveSession.args("job_id", job.optString("id"),
                      "contributor", contributor), response -> {
                    message(response.optBoolean("approved") ? "Ingest approved."
                        : "File changed or is still in use.");
                    render();
                  })));
              inboxLayout.addView(approve);
            }
            if (inbox.optBoolean("more")) {
              TextView more = new TextView(activity);
              more.setText("More files are awaiting approval.");
              inboxLayout.addView(more);
            }
          }, error -> {
            if (activity.currentPage(generation) && revision == renderRevision) {
              inboxPending = false;
              session.reportFailure(error);
            }
          });
        }
        uploadHandler.postDelayed(this, 15_000);
      }
    };
    ingestRefresh.run();
  }

  private void review(String itemId) {
    request("review", ArchiveSession.args("item_id", itemId, "excluded", seen,
        "include_nsfw", session.nsfw()), item -> {
      if (!item.optBoolean("found")) {
        text("No more items to review.");
        return;
      }
      String id = item.optString("item_id");
      text(item.optString("name") + "\n" + item.optString("classification"));
      image(item.optString("preview", ""));
      text("Tags: " + item.optString("tags", "[]"));
      JSONArray suggestions = item.optJSONArray("suggestions");
      if (suggestions == null) suggestions = new JSONArray();
      JSONArray reviewIds = new JSONArray();
      for (int i = 0; i < suggestions.length(); i++) {
        JSONObject suggestion = suggestions.optJSONObject(i);
        if (suggestion == null) continue;
        Object reviewId = suggestion.opt("id");
        reviewIds.put(reviewId);
        button("Accept: " + suggestion.optString("suggestion"), () ->
            request("accept", ArchiveSession.args("item_id", id, "review_id", reviewId,
                "include_nsfw", session.nsfw()), ignored -> rerenderReview(id)));
      }
      button("Add tags", () -> prompt("Tags (comma separated)", "", tags ->
          request("tag", ArchiveSession.args("item_id", id, "tag_name", tags,
              "include_nsfw", session.nsfw()), ignored -> rerenderReview(id))));
      button("Confirm all tags", () -> request("confirm-all", ArchiveSession.args(
          "item_id", id, "include_nsfw", session.nsfw()), ignored -> rerenderReview(id)));
      button("Mark NSFW", () -> request("classify", ArchiveSession.args("item_id", id,
          "nsfw", true, "include_nsfw", session.nsfw()), ignored -> {
            seen.put(id);
            rerenderReview(null);
          }));
      button("Mark not NSFW", () -> request("classify", ArchiveSession.args("item_id", id,
          "nsfw", false, "include_nsfw", session.nsfw()), ignored -> rerenderReview(id)));
      button("Finish review", () -> request("finish", ArchiveSession.args("item_id", id,
          "review_ids", reviewIds, "include_nsfw", session.nsfw()), result -> {
            if (!result.optBoolean("found") || !result.optBoolean("remaining_tags")) seen.put(id);
            rerenderReview(result.optBoolean("remaining_tags") ? id : null);
          }));
      button("Skip", () -> {
        seen.put(id);
        rerenderReview(null);
      });
    });
  }

  private void rerenderReview(String itemId) {
    layout.removeAllViews();
    review(itemId);
  }

  private void faceReview() {
    request("face", ArchiveSession.args("excluded", seen, "include_nsfw", session.nsfw()),
        face -> {
          if (!face.optBoolean("found")) {
            text("No more faces to review.");
            return;
          }
          String id = face.optString("face_id");
          String suggested = face.optString("suggested", "");
          text(face.optString("name") + " - " + face.optString("status"));
          image(face.optString("preview", ""));
          if (!suggested.isEmpty() && !"null".equals(suggested)) {
            button("Confirm " + suggested, () -> assignFace(id, suggested));
          }
          button("Name or correct", () -> prompt("Person name", "", name -> assignFace(id, name)));
          button("Skip", () -> {
            seen.put(id);
            render();
          });
        });
  }

  private void deletionReview() {
    request("deletion-list", ArchiveSession.args("offset", offset,
        "include_nsfw", session.nsfw()), result -> {
      text("Unreviewed media checks: " + result.optInt("queued")
          + " (retrying: " + result.optInt("retrying") + ")");
      JSONArray entries = result.optJSONArray("items");
      if (entries == null || entries.length() == 0) text("No suggested deletions.");
      else for (int i = 0; i < entries.length(); i++) {
        JSONObject item = entries.optJSONObject(i);
        if (item == null) continue;
        ImageView preview = new ImageView(activity);
        preview.setAdjustViewBounds(true);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        layout.addView(preview, new LinearLayout.LayoutParams(-1, activity.dp(220)));
        session.preview(preview, item.optString("id"), false);
        text(item.optString("name") + "\n" + item.optString("reason"));
        for (String decision : new String[] {"keep", "archive", "delete"}) {
          String label = decision.substring(0, 1).toUpperCase() + decision.substring(1);
          button(label, () -> request("deletion-decide", ArchiveSession.args(
              "item_id", item.optString("id"), "decision", decision,
              "include_nsfw", session.nsfw()), response -> {
                if (!response.optBoolean("found")) {
                  message(response.optBoolean("blocked_by_series")
                      ? "Remove this item from its series first."
                      : response.optBoolean("blocked_by_collection")
                          ? "Remove this item from its collections first."
                          : "This suggestion is no longer available.");
                }
                render();
              }));
        }
      }
      pages(result.optBoolean("more"), 30);
    });
  }

  private void assignFace(String id, String name) {
    request("face-assign", ArchiveSession.args("face_id", id, "person_name", name,
        "include_nsfw", session.nsfw()), ignored -> {
          seen.put(id);
          render();
        });
  }
}
