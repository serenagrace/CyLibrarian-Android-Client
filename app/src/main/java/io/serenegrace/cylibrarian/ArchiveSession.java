package io.serenegrace.cylibrarian;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;
import android.widget.ImageView;
import android.widget.Toast;
import java.io.IOException;
import java.io.EOFException;
import java.io.InterruptedIOException;
import java.lang.ref.WeakReference;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.net.ssl.SSLException;
import okhttp3.Response;
import org.json.JSONException;
import org.json.JSONObject;

final class ArchiveSession {
  private static final long CONNECTION_TOAST_COOLDOWN = 30_000;
  private static long lastConnectionToast = -1;
  interface Work<T> {
    T run() throws Exception;
  }

  private final Activity activity;
  private final ExecutorService executor = Executors.newFixedThreadPool(3);
  private final ExecutorService imageExecutor = Executors.newFixedThreadPool(3);
  private final Handler main = new Handler(Looper.getMainLooper());
  private final Settings settings;
  private final PreviewDiskCache diskPreviews;
  private final LruCache<String, Bitmap> previews = new LruCache<>(
      (int) Math.min(32L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8)) {
    @Override
    protected int sizeOf(String key, Bitmap value) {
      return value.getByteCount();
    }
  };
  private final Map<String, ArrayList<WeakReference<ImageView>>> loadingPreviews = new HashMap<>();
  private ArchiveApi api;
  private volatile boolean closed;
  private volatile boolean foreground = true;

  ArchiveSession(Activity activity) {
    this.activity = activity;
    settings = new Settings(activity);
    diskPreviews = new PreviewDiskCache(activity.getCacheDir());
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

  void setForeground(boolean value) {
    foreground = value;
  }

  boolean foreground() {
    return foreground;
  }

  static boolean connectionFailure(Throwable error) {
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof SSLException) return false;
      if (cause == cause.getCause()) break;
    }
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof ConnectException || cause instanceof SocketException
          || cause instanceof UnknownHostException || cause instanceof InterruptedIOException
          || cause instanceof EOFException) return true;
      if (cause instanceof IOException && cause.getMessage() != null
          && cause.getMessage().matches("Canalave returned HTTP 50[234]")) return true;
      if (cause == cause.getCause()) break;
    }
    return false;
  }

  static String errorMessage(Exception error) {
    if (connectionFailure(error)) return "Unable to connect to Canalave Server";
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof SSLException) return BackupNotifications.message(error);
      if (cause == cause.getCause()) break;
    }
    String message = error.getMessage();
    if (message == null) return "Could not contact Canalave.";
    if (error instanceof IOException && (message.contains("://")
        || message.matches("(?s).*\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b.*")))
      return "Unable to connect to Canalave Server";
    return message;
  }

  void reportFailure(Exception error) {
    String message = errorMessage(error);
    boolean connection = connectionFailure(error)
        || message.equals("Unable to connect to Canalave Server");
    if (connection && !foreground) return;
    if (connection) {
      synchronized (ArchiveSession.class) {
        long now = SystemClock.elapsedRealtime();
        if (lastConnectionToast >= 0 && now - lastConnectionToast < CONNECTION_TOAST_COOLDOWN)
          return;
        lastConnectionToast = now;
      }
    }
    Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
  }

  <T> void run(Work<T> work, Consumer<T> success) {
    run(executor, work, success, this::reportFailure);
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
      ArchiveApi archive = api();
      String diskKey = archive.origin() + "\n" + key;
      Bitmap saved = diskPreviews.get(diskKey);
      if (saved != null) {
        synchronized (previews) {
          if (!closed) previews.put(key, saved);
        }
        return saved;
      }
      for (int attempt = 0; ; attempt++) {
        try (Response response = archive.media(id, includeNsfw, true, trash)) {
          if (response.body() == null) throw new IOException("Empty preview");
          BitmapFactory.Options options = new BitmapFactory.Options();
          options.inSampleSize = 2;
          Bitmap bitmap = BitmapFactory.decodeStream(response.body().byteStream(), null, options);
          if (bitmap == null) throw new IOException("Could not decode preview");
          synchronized (previews) {
            if (!closed) previews.put(key, bitmap);
          }
          if (!closed) diskPreviews.put(diskKey, bitmap);
          return bitmap;
        } catch (IOException error) {
          boolean decode = "Could not decode preview".equals(error.getMessage())
              || "Empty preview".equals(error.getMessage());
          if (closed || attempt >= 2 || (!decode && !connectionFailure(error))) throw error;
          Thread.sleep(attempt == 0 ? 300 : 1000);
        }
      }
    }, bitmap -> {
      ArrayList<WeakReference<ImageView>> targets = loadingPreviews.remove(key);
      if (targets != null) for (WeakReference<ImageView> reference : targets) {
        ImageView target = reference.get();
        if (target != null && key.equals(target.getTag())) target.setImageBitmap(bitmap);
      }
    }, ignored -> {
      ArrayList<WeakReference<ImageView>> targets = loadingPreviews.remove(key);
      if (targets != null) for (WeakReference<ImageView> reference : targets) {
        ImageView target = reference.get();
        if (target != null && key.equals(target.getTag())) {
          target.setImageResource(R.drawable.ic_preview_unavailable);
          target.setContentDescription(target.getContentDescription() + " - preview unavailable");
        }
      }
    });
  }

  void close() {
    closed = true;
    executor.shutdownNow();
    imageExecutor.shutdownNow();
    synchronized (previews) {
      previews.evictAll();
    }
    loadingPreviews.clear();
  }
}
