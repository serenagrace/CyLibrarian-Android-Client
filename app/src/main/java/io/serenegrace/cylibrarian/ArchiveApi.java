package io.serenegrace.cylibrarian;

import android.content.ContentResolver;
import android.net.Uri;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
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

  private final String origin;
  private final String password;
  private final OkHttpClient client;
  private String cookie;

  ArchiveApi(String origin, String password) {
    this(
        origin,
        password,
        new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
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
        if (output.size() + n > 65536) throw new IOException("Canalave response too large");
        output.write(buffer, 0, n);
      }
      return new JSONObject(output.toString("UTF-8"));
    }
  }

  private RequestBody json(JSONObject value) {
    return RequestBody.create(value.toString(), MediaType.get("application/json; charset=utf-8"));
  }

  void login() throws Exception {
    JSONObject data =
        password.isEmpty() ? new JSONObject() : new JSONObject().put("password", password);
    try (Response response =
        client.newCall(request("/canalave/api/login").post(json(data)).build()).execute()) {
      response(response);
      String header = response.header("Set-Cookie");
      if (header == null || !header.startsWith("__Secure-canalave="))
        throw new IOException("Canalave login did not return a session");
      cookie = header.split(";", 2)[0];
    }
  }

  boolean found(String digest, String contributor) throws Exception {
    RequestBody body = json(new JSONObject().put("sha256", digest).put("contributor", contributor));
    try (Response response =
        client.newCall(request("/canalave/mobile/status").post(body).build()).execute()) {
      return response(response).getBoolean("found");
    }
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
}
