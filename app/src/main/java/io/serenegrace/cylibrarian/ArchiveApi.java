package io.serenegrace.cylibrarian;

import android.content.ContentResolver;
import android.net.Uri;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLException;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;
import org.json.JSONObject;

final class ArchiveApi {
  interface Continue {
    boolean allowed();
  }

  interface TransferProgress {
    void update(long bytes);
  }

  static final class BackupTimeout extends SocketTimeoutException {
    BackupTimeout(String message, IOException cause) {
      super(message);
      initCause(cause);
    }
  }

  private final String origin;
  private final String password;
  private final OkHttpClient client;
  private volatile String cookie;

  ArchiveApi(String origin, String password) {
    this(
        origin,
        password,
        new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(150, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build());
  }

  ArchiveApi(String origin, String password, OkHttpClient client) {
    this.origin = origin;
    this.password = password;
    this.client = client;
  }

  String origin() {
    return origin;
  }

  private Request.Builder request(String path) {
    Request.Builder builder = new Request.Builder().url(origin + path).header("Origin", origin);
    if (cookie != null) builder.header("Cookie", cookie);
    return builder;
  }

  private JSONObject response(Response response) throws Exception {
    if (!response.isSuccessful())
      throw new IOException("Canalave returned HTTP " + response.code());
    if (response.code() == 204) return new JSONObject();
    if (response.body() == null) throw new IOException("Empty Canalave response");
    try (InputStream input = response.body().byteStream();
        ByteArrayOutputStream output = new ByteArrayOutputStream()) {
      byte[] buffer = new byte[4096];
      int n;
      while ((n = input.read(buffer)) != -1) {
        if (output.size() + n > 2 * 1024 * 1024)
          throw new IOException("Canalave response too large");
        output.write(buffer, 0, n);
      }
      return new JSONObject(output.toString("UTF-8"));
    }
  }

  private RequestBody json(JSONObject value) {
    return RequestBody.create(value.toString(), MediaType.get("application/json; charset=utf-8"));
  }

  synchronized void login() throws Exception {
    JSONObject data =
        password.isEmpty() ? new JSONObject() : new JSONObject().put("password", password);
    for (int attempt = 0; ; attempt++) {
      try (Response response =
          client.newCall(request("/canalave/api/login").post(json(data)).build()).execute()) {
        response(response);
        String header = response.header("Set-Cookie");
        if (header == null || !header.startsWith("__Secure-canalave="))
          throw new IOException("Canalave login did not return a session");
        cookie = header.split(";", 2)[0];
        return;
      } catch (IOException error) {
        if (attempt >= 2 || !backupRetryable(error))
          throw backupFailure(error, "Signing in to Canalave timed out");
        Thread.sleep(500L * (attempt + 1));
      }
    }
  }

  JSONObject call(String operation, JSONObject arguments) throws Exception {
    if (!operation.matches("[a-z][a-z-]*")) throw new IllegalArgumentException("Invalid operation");
    for (int attempt = 0; ; attempt++) {
      try {
        return callOnce(operation, arguments);
      } catch (IOException error) {
        if (!"browse".equals(operation) || attempt > 0 || !retryable(error)) throw error;
        Thread.sleep(250);
      }
    }
  }

  private static boolean retryable(IOException error) {
    if (Thread.currentThread().isInterrupted()) return false;
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof SSLException || cause instanceof InterruptedIOException) return false;
      if (cause == cause.getCause()) break;
    }
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof SocketException || cause instanceof UnknownHostException
          || cause instanceof EOFException) return true;
      if (cause == cause.getCause()) break;
    }
    return false;
  }

  private JSONObject callOnce(String operation, JSONObject arguments) throws Exception {
    RequestBody body = json(arguments);
    for (int attempt = 0; attempt < 2; attempt++) {
      ensureSession();
      String session = cookie;
      try (Response response =
          client.newCall(request("/canalave/api/" + operation).post(body).build()).execute()) {
        if (response.code() != 401 || attempt == 1) return response(response);
        expireSession(session);
      }
    }
    throw new IOException("Canalave session expired");
  }

  Response media(String itemId, boolean includeNsfw, boolean preview, boolean trash)
      throws Exception {
    for (int attempt = 0; ; attempt++) {
      try {
        return mediaOnce(itemId, includeNsfw, preview, trash);
      } catch (IOException error) {
        if (attempt > 0 || !retryable(error)) throw error;
        Thread.sleep(250);
      }
    }
  }

  private Response mediaOnce(String itemId, boolean includeNsfw, boolean preview, boolean trash)
      throws Exception {
    String path = mediaPath(itemId, includeNsfw, preview, trash);
    for (int attempt = 0; attempt < 2; attempt++) {
      ensureSession();
      String session = cookie;
      Response response = client.newCall(request(path).get().build()).execute();
      if (response.isSuccessful()) return response;
      int code = response.code();
      response.close();
      if (code != 401 || attempt == 1) throw new IOException("Canalave returned HTTP " + code);
      expireSession(session);
    }
    throw new IOException("Canalave session expired");
  }

  private String mediaPath(String itemId, boolean includeNsfw, boolean preview, boolean trash) {
    return
        "/canalave/media/"
            + UUID.fromString(itemId)
            + "?include_nsfw="
            + includeNsfw
            + "&preview="
            + preview
            + "&trash="
            + trash;
  }

  String mediaUrl(String itemId, boolean includeNsfw) {
    return origin + mediaPath(itemId, includeNsfw, false, false);
  }

  synchronized Map<String, String> mediaHeaders() throws Exception {
    ensureSession();
    Map<String, String> headers = new HashMap<>();
    headers.put("Origin", origin);
    headers.put("Cookie", cookie);
    return headers;
  }

  private synchronized void ensureSession() throws Exception {
    if (cookie == null) login();
  }

  private synchronized void expireSession(String oldCookie) {
    if (oldCookie != null && oldCookie.equals(cookie)) cookie = null;
  }

  boolean found(String digest, String contributor) throws Exception {
    RequestBody body = json(new JSONObject().put("sha256", digest).put("contributor", contributor));
    for (int attempt = 0; ; attempt++) {
      ensureSession();
      String session = cookie;
      try (Response response =
          client.newCall(request("/canalave/mobile/status").post(body).build()).execute()) {
        if (response.code() == 401 && attempt == 0) {
          expireSession(session);
          continue;
        }
        return response(response).getBoolean("found");
      } catch (IOException error) {
        if (attempt >= 2 || !backupRetryable(error))
          throw backupFailure(error, "Checking backup status timed out");
        Thread.sleep(500L * (attempt + 1));
      }
    }
  }

  private static boolean backupRetryable(IOException error) {
    if (Thread.currentThread().isInterrupted()) return false;
    boolean timedOut = false;
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof SSLException) return false;
      if (cause instanceof SocketTimeoutException) timedOut = true;
      else if (cause instanceof InterruptedIOException)
        return false;
      if (cause == cause.getCause()) break;
    }
    return timedOut || retryable(error)
        || (error.getMessage() != null
            && error.getMessage().matches("Canalave returned HTTP 50[234]"));
  }

  private static IOException backupFailure(IOException error, String message) {
    if (!backupRetryable(error)) return error;
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof SocketTimeoutException) return new BackupTimeout(message, error);
      if (cause == cause.getCause()) break;
    }
    return error;
  }

  boolean upload(
      ContentResolver resolver,
      Uri uri,
      String name,
      String contributor,
      String digest,
      Continue allowed,
      TransferProgress progress)
      throws Exception {
    RequestBody body =
        new RequestBody() {
          @Override
          public MediaType contentType() {
            return MediaType.get("application/octet-stream");
          }

          @Override
          public boolean isOneShot() {
            return true;
          }

          @Override
          public void writeTo(BufferedSink sink) throws IOException {
            try (InputStream input = resolver.openInputStream(uri)) {
              if (input == null) throw new IOException("Photo no longer available");
              byte[] buffer = new byte[65536];
              int n;
              long sent = 0;
              while ((n = input.read(buffer)) != -1) {
                if (!allowed.allowed()) throw new IOException("Backup paused");
                sink.write(buffer, 0, n);
                sent += n;
                progress.update(sent);
              }

            }
          }
        };
    Request upload =
        request("/canalave/mobile/upload")
            .header("X-Content-SHA256", digest)
            .header(
                "X-Filename",
                Base64.encodeToString(name.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP))
            .header(
                "X-Contributor",
                Base64.encodeToString(contributor.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP))
            .post(body)
            .build();
    try (Response response = client.newCall(upload).execute()) {
      JSONObject result = response(response);
      if (!result.getBoolean("found")) throw new IOException("Canalave did not accept photo");
      return result.getBoolean("queued");
    }
  }

  boolean uploadArchive(
      File archive, String contributor, String digest, Continue allowed, TransferProgress progress)
      throws Exception {
    RequestBody body = new RequestBody() {
      @Override public MediaType contentType() {
        return MediaType.get("application/octet-stream");
      }

      @Override public long contentLength() {
        return archive.length();
      }

      @Override public boolean isOneShot() {
        return true;
      }

      @Override public void writeTo(BufferedSink sink) throws IOException {
        String upload = UploadProgress.begin(archive.length());
        try (InputStream input = new FileInputStream(archive)) {
          byte[] buffer = new byte[65536];
          int n;
          long sent = 0;
          while ((n = input.read(buffer)) != -1) {
            if (!allowed.allowed()) throw new IOException("Upload cancelled");
            sink.write(buffer, 0, n);
            sent += n;
            UploadProgress.update(upload, sent);
            progress.update(sent);
          }
        } finally {
          UploadProgress.finish(upload);
        }
      }
    };
    OkHttpClient uploadClient = client.newBuilder().readTimeout(6, TimeUnit.MINUTES)
        .writeTimeout(2, TimeUnit.MINUTES).build();
    boolean refreshed = false;
    for (int attempt = 0; ; ) {
      ensureSession();
      String session = cookie;
      Request upload = request("/canalave/mobile/upload")
          .header("X-Content-SHA256", digest)
          .header("X-Filename", Base64.encodeToString(
              "photos.tgz".getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP))
          .header("X-Contributor", Base64.encodeToString(
              contributor.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP))
          .post(body).build();
      try (Response response = uploadClient.newCall(upload).execute()) {
        if (response.code() == 401 && !refreshed) {
          expireSession(session);
          refreshed = true;
          continue;
        }
        JSONObject result = response(response);
        if (!result.getBoolean("found")) throw new IOException("Canalave did not accept photos");
        return result.getBoolean("queued");
      } catch (IOException error) {
        if (!allowed.allowed()) throw error;
        if (attempt >= 1 || !backupRetryable(error))
          throw backupFailure(error, "Uploading or waiting for Canalave timed out");
        attempt++;
        Thread.sleep(1000);
      }
    }
  }
}
