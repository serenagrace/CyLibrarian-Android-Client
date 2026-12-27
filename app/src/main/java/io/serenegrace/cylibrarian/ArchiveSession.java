package io.serenegrace.cylibrarian;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import android.widget.Toast;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import okhttp3.Response;
import org.json.JSONException;
import org.json.JSONObject;

final class ArchiveSession {
  interface Work<T> {
    T run() throws Exception;
  }

  private final Activity activity;
  private final ExecutorService executor = Executors.newFixedThreadPool(3);
  private final ExecutorService imageExecutor = Executors.newFixedThreadPool(3);
  private final Handler main = new Handler(Looper.getMainLooper());
  private final Settings settings;
  private final LruCache<String, Bitmap> previews = new LruCache<>(12 * 1024 * 1024) {
    @Override
    protected int sizeOf(String key, Bitmap value) {
      return value.getByteCount();
    }
  };
  private final Map<String, ArrayList<WeakReference<ImageView>>> loadingPreviews = new HashMap<>();
  private ArchiveApi api;
  private volatile boolean closed;

  ArchiveSession(Activity activity) {
    this.activity = activity;
    settings = new Settings(activity);
  }

  synchronized ArchiveApi api() throws Exception {
    if (api == null) {
      String origin = settings.prefs.getString("origin", "");
      if (origin.isEmpty()) throw new IOException("Set the Canalave address in Settings first.");
      api = new ArchiveApi(origin, settings.password());
    }
    return api;
  }

  boolean nsfw() {
    return settings.prefs.getBoolean("developer_mode", false)
        && settings.prefs.getBoolean("include_nsfw", false);
  }

  static JSONObject args(Object... values) {
    JSONObject result = new JSONObject();
    try {
      for (int i = 0; i < values.length; i += 2) {
        result.put((String) values[i], values[i + 1] == null ? JSONObject.NULL : values[i + 1]);
      }
      return result;
    } catch (JSONException error) {
      throw new IllegalArgumentException(error);
    }
  }

  JSONObject call(String operation, JSONObject arguments) throws Exception {
    return api().call(operation, arguments);
  }

  <T> void run(Work<T> work, Consumer<T> success) {
    run(executor, work, success, error -> {
      String message = error.getMessage();
      Toast.makeText(activity, message == null ? "Could not contact Canalave." : message,
          Toast.LENGTH_LONG).show();
    });
  }

  <T> void run(Work<T> work, Consumer<T> success, Consumer<Exception> failure) {
    run(executor, work, success, failure);
  }

  private <T> void run(ExecutorService pool, Work<T> work, Consumer<T> success,
      Consumer<Exception> failure) {
    pool.execute(() -> {
      try {
        T value = work.run();
        main.post(() -> {
          if (!closed && !activity.isFinishing() && !activity.isDestroyed()) success.accept(value);
        });
      } catch (Exception error) {
        main.post(() -> {
          if (!closed && !activity.isFinishing() && !activity.isDestroyed()) failure.accept(error);
        });
      }
    });
  }

  void preview(ImageView image, String id, boolean trash) {
    boolean includeNsfw = nsfw();
    String key = id + ":" + trash + ":" + includeNsfw;
    image.setTag(key);
    Bitmap cached = previews.get(key);
    image.setImageBitmap(cached);
    if (cached != null) return;
    ArrayList<WeakReference<ImageView>> waiting = loadingPreviews.get(key);
    if (waiting != null) {
      waiting.add(new WeakReference<>(image));
      return;
    }
    waiting = new ArrayList<>();
    waiting.add(new WeakReference<>(image));
    loadingPreviews.put(key, waiting);
    run(imageExecutor, () -> {
      try (Response response = api().media(id, includeNsfw, true, trash)) {
        if (response.body() == null) throw new IOException("Empty preview");
        Bitmap bitmap = BitmapFactory.decodeStream(response.body().byteStream());
        if (bitmap != null) previews.put(key, bitmap);
        return bitmap;
      }
    }, bitmap -> {
      ArrayList<WeakReference<ImageView>> targets = loadingPreviews.remove(key);
      if (targets != null) for (WeakReference<ImageView> reference : targets) {
        ImageView target = reference.get();
        if (target != null && key.equals(target.getTag())) target.setImageBitmap(bitmap);
      }
    }, ignored -> loadingPreviews.remove(key));
  }

  void close() {
    closed = true;
    executor.shutdownNow();
    imageExecutor.shutdownNow();
    previews.evictAll();
    loadingPreviews.clear();
  }
}
