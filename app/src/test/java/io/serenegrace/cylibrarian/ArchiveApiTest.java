package io.serenegrace.cylibrarian;

import static org.junit.Assert.*;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.io.InterruptedIOException;
import java.io.IOException;
import javax.net.ssl.SSLException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.tls.HandshakeCertificates;
import okhttp3.tls.HeldCertificate;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ArchiveApiTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  @Test
  public void retriesTransientBrowseFailuresButNeverRetriesMutations() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse().setResponseCode(204)
          .addHeader("Set-Cookie", "__Secure-canalave=session; Path=/canalave; Secure"));
      server.enqueue(new MockResponse().setBody("{\"items\":[]}"));
      server.start();
      AtomicInteger browseAttempts = new AtomicInteger();
      AtomicInteger mutationAttempts = new AtomicInteger();
      OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
        String path = chain.request().url().encodedPath();
        if (path.endsWith("/browse") && browseAttempts.incrementAndGet() == 1)
          throw new ConnectException("transient connection failure");
        if (path.endsWith("/item-trash")) {
          mutationAttempts.incrementAndGet();
          throw new ConnectException("uncertain mutation");
        }
        return chain.proceed(chain.request());
      }).build();
      ArchiveApi api = new ArchiveApi(server.url("/").toString().replaceAll("/$", ""), "", client);
      assertTrue(api.call("browse", new org.json.JSONObject()).has("items"));
      assertEquals(2, browseAttempts.get());
      try {
        api.call("item-trash", new org.json.JSONObject());
        fail("Mutation should fail without retrying");
      } catch (ConnectException expected) {
        assertEquals(1, mutationAttempts.get());
      }
    }
  }

  @Test
  public void doesNotRetryTlsOrInterruptedReadFailures() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.start();
      for (IOException failure : new IOException[] {
          new SSLException("TLS failed", new ConnectException("connection")),
          new InterruptedIOException("cancelled")}) {
        server.enqueue(new MockResponse().setResponseCode(204)
            .addHeader("Set-Cookie", "__Secure-canalave=session; Path=/canalave; Secure"));
        AtomicInteger attempts = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
          if (chain.request().url().encodedPath().endsWith("/browse")) {
            attempts.incrementAndGet();
            throw failure;
          }
          return chain.proceed(chain.request());
        }).build();
        ArchiveApi api = new ArchiveApi(
            server.url("/").toString().replaceAll("/$", ""), "", client);
        try {
          api.call("browse", new org.json.JSONObject());
          fail("Read should fail without retrying");
        } catch (IOException expected) {
          assertEquals(1, attempts.get());
        }
      }
    }
  }

  @Test
  public void retriesTransientBackupLoginTimeouts() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse().setResponseCode(204)
          .addHeader("Set-Cookie", "__Secure-canalave=session; Path=/canalave; Secure"));
      server.start();
      AtomicInteger attempts = new AtomicInteger();
      OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
        if (chain.request().url().encodedPath().endsWith("/login")) {
          int attempt = attempts.incrementAndGet();
          if (attempt == 1) throw new SocketTimeoutException("login timeout");
          if (attempt == 2) throw new IOException("wrapped", new SocketTimeoutException("timeout"));
        }
        return chain.proceed(chain.request());
      }).build();
      ArchiveApi api = new ArchiveApi(server.url("/").toString().replaceAll("/$", ""), "", client);
      api.login();
      assertEquals(3, attempts.get());
      assertEquals("/canalave/api/login", server.takeRequest(5, TimeUnit.SECONDS).getPath());
    }
  }

  @Test
  public void doesNotRetryTlsOrInterruptedLoginFailures() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.start();
      for (IOException failure : new IOException[] {
          new SSLException("TLS failed", new SocketTimeoutException("timeout")),
          new InterruptedIOException("cancelled")}) {
        AtomicInteger attempts = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
          attempts.incrementAndGet();
          throw failure;
        }).build();
        ArchiveApi api = new ArchiveApi(
            server.url("/").toString().replaceAll("/$", ""), "", client);
        try {
          api.login();
          fail("Login should fail without retrying");
        } catch (IOException expected) {
          assertEquals(1, attempts.get());
        }
      }
    }
  }

  @Test
  public void reportsWhichBackupRequestTimedOutAfterRetries() throws Exception {
    String[] paths = {"/login", "/mobile/status", "/mobile/upload"};
    String[] messages = {
        "Signing in to Canalave timed out",
        "Checking backup status timed out",
        "Uploading or waiting for Canalave timed out"
    };
    for (int i = 0; i < paths.length; i++) {
      try (MockWebServer server = new MockWebServer()) {
        if (i != 0) server.enqueue(new MockResponse().setResponseCode(204)
            .addHeader("Set-Cookie", "__Secure-canalave=session; Path=/canalave; Secure"));
        server.start();
        String path = paths[i];
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
          if (chain.request().url().encodedPath().endsWith(path))
            throw new SocketTimeoutException("timeout");
          return chain.proceed(chain.request());
        }).build();
        ArchiveApi api = new ArchiveApi(
            server.url("/").toString().replaceAll("/$", ""), "", client);
        try {
          api.login();
          if (i == 1) api.found("a".repeat(64), "Tester");
          if (i == 2) {
            File archive = temporary.newFile("timeout.tgz");
            Files.write(archive.toPath(), new byte[] {1, 2, 3});
            api.uploadArchive(archive, "Tester", "b".repeat(64), () -> true, bytes -> {});
          }
          fail("Backup request should time out");
        } catch (ArchiveApi.BackupTimeout expected) {
          assertEquals(messages[i], expected.getMessage());
          assertEquals(messages[i], BackupJob.errorMessage(expected));
          assertTrue(expected.getCause() instanceof SocketTimeoutException);
        }
      }
    }
  }

  @Test
  public void retriesIdempotentBackupStatusAndAmbiguousArchiveTimeouts() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse().setResponseCode(204)
          .addHeader("Set-Cookie", "__Secure-canalave=session; Path=/canalave; Secure"));
      server.enqueue(new MockResponse().setBody("{\"found\":false}"));
      server.enqueue(new MockResponse().setBody("{\"found\":true,\"queued\":true}"));
      server.enqueue(new MockResponse().setBody("{\"found\":true,\"queued\":false}"));
      server.start();
      AtomicInteger checks = new AtomicInteger(), uploads = new AtomicInteger();
      OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
        String path = chain.request().url().encodedPath();
        if (path.endsWith("/mobile/status") && checks.incrementAndGet() == 1)
          throw new SocketTimeoutException("status timeout");
        if (path.endsWith("/mobile/upload") && uploads.incrementAndGet() == 1) {
          chain.proceed(chain.request()).close();
          throw new SocketTimeoutException("response lost after acceptance");
        }
        return chain.proceed(chain.request());
      }).build();
      ArchiveApi api = new ArchiveApi(server.url("/").toString().replaceAll("/$", ""), "", client);
      assertFalse(api.found("a".repeat(64), "Tester"));
      File archive = temporary.newFile("photos.tgz");
      Files.write(archive.toPath(), new byte[] {1, 2, 3});
      assertFalse(api.uploadArchive(archive, "Tester", "b".repeat(64), () -> true, bytes -> {}));
      assertEquals(2, checks.get());
      assertEquals(2, uploads.get());
      assertEquals("/canalave/api/login", server.takeRequest(5, TimeUnit.SECONDS).getPath());
      assertEquals("/canalave/mobile/status", server.takeRequest(5, TimeUnit.SECONDS).getPath());
      RecordedRequest first = server.takeRequest(5, TimeUnit.SECONDS);
      RecordedRequest second = server.takeRequest(5, TimeUnit.SECONDS);
      assertEquals("/canalave/mobile/upload", first.getPath());
      assertEquals(first.getHeader("X-Content-SHA256"), second.getHeader("X-Content-SHA256"));
      assertArrayEquals(first.getBody().readByteArray(), second.getBody().readByteArray());
    }
  }

  public static final class PhotoProvider extends ContentProvider {
    File file;

    @Override
    public boolean onCreate() {
      return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode)
        throws java.io.FileNotFoundException {
      return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(
        Uri uri, String[] projection, String selection, String[] args, String sort) {
      if ("missing".equals(uri.getLastPathSegment())) return null;
      MatrixCursor cursor = new MatrixCursor(projection);
      cursor.addRow(new Object[] {"photo.jpg"});
      return cursor;
    }

    @Override
    public String getType(Uri uri) {
      return "image/jpeg";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
      return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
      return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
      return 0;
    }
  }

  @Test
  public void authenticatedStatusAndStreamingUpload() throws Exception {
    HeldCertificate certificate =
        new HeldCertificate.Builder().addSubjectAlternativeName("localhost").build();
    HandshakeCertificates serverCerts =
        new HandshakeCertificates.Builder().heldCertificate(certificate).build();
    HandshakeCertificates clientCerts =
        new HandshakeCertificates.Builder()
            .addTrustedCertificate(certificate.certificate())
            .build();
    MockWebServer server = new MockWebServer();
    server.useHttps(serverCerts.sslSocketFactory(), false);
    try {
      server.enqueue(
          new MockResponse()
              .setResponseCode(204)
              .addHeader("Set-Cookie", "__Secure-canalave=session; Path=/canalave; Secure"));
      server.enqueue(new MockResponse().setBody("{\"found\":false}"));
      server.enqueue(new MockResponse().setBody("{\"found\":true,\"queued\":true}"));
      server.enqueue(new MockResponse().setBody("{\"found\":true,\"queued\":false}"));
      server.start();
      PhotoProvider provider = new PhotoProvider();
      ProviderInfo info = new ProviderInfo();
      info.authority = "photos.test";
      provider.attachInfo(RuntimeEnvironment.getApplication(), info);
      provider.file = temporary.newFile("photo.jpg");
      byte[] photo = "test photo".getBytes(StandardCharsets.UTF_8);
      Files.write(provider.file.toPath(), photo);
      ShadowContentResolver.registerProviderInternal("photos.test", provider);
      String origin = server.url("/").toString().replaceAll("/$", "");
      OkHttpClient client =
          new OkHttpClient.Builder()
              .sslSocketFactory(clientCerts.sslSocketFactory(), clientCerts.trustManager())
              .build();
      ArchiveApi api = new ArchiveApi(origin, "test-password", client);
      api.login();
      assertEquals(
          origin + "/canalave/media/00000000-0000-0000-0000-000000000001"
              + "?include_nsfw=true&preview=false&trash=false",
          api.mediaUrl("00000000-0000-0000-0000-000000000001", true));
      assertEquals("__Secure-canalave=session", api.mediaHeaders().get("Cookie"));
      assertEquals(origin, api.mediaHeaders().get("Origin"));
      String digest = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
      assertFalse(api.found(digest, "Tester"));
      AtomicLong sent = new AtomicLong();
      assertTrue(
          api.upload(
              RuntimeEnvironment.getApplication().getContentResolver(),
              Uri.parse("content://photos.test/1"),
              "photo.jpg",
              "Tester",
              digest,
              () -> true,
              sent::set));
      assertEquals(photo.length, sent.get());
      assertFalse(
          api.upload(
              RuntimeEnvironment.getApplication().getContentResolver(),
              Uri.parse("content://photos.test/1"),
              "photo.jpg",
              "Tester",
              digest,
              () -> true,
              bytes -> {}));
      RecordedRequest login = server.takeRequest(5, TimeUnit.SECONDS);
      RecordedRequest status = server.takeRequest(5, TimeUnit.SECONDS);
      RecordedRequest upload = server.takeRequest(5, TimeUnit.SECONDS);
      assertEquals("/canalave/api/login", login.getPath());
      assertEquals(origin, login.getHeader("Origin"));
      assertEquals("/canalave/mobile/status", status.getPath());
      assertEquals("__Secure-canalave=session", status.getHeader("Cookie"));
      String statusBody = status.getBody().readUtf8();
      assertEquals(digest, new org.json.JSONObject(statusBody).getString("sha256"));
      assertEquals("Tester", new org.json.JSONObject(statusBody).getString("contributor"));
      assertEquals("/canalave/mobile/upload", upload.getPath());
      assertEquals(digest, upload.getHeader("X-Content-SHA256"));
      assertEquals("VGVzdGVy", upload.getHeader("X-Contributor"));
      assertArrayEquals(photo, upload.getBody().readByteArray());
    } finally {
      server.shutdown();
    }
  }

    @Test
    public void manualUploadProcessesMultiplePhotosAndReportsFailures() throws Exception {
      try (MockWebServer server = new MockWebServer()) {
        server.enqueue(new MockResponse().setResponseCode(204)
            .addHeader("Set-Cookie", "__Secure-canalave=session; Path=/canalave; Secure"));
        server.enqueue(new MockResponse().setBody("{\"found\":false}"));
        server.enqueue(new MockResponse().setBody("{\"found\":false}"));
        server.enqueue(new MockResponse().setBody("{\"found\":true,\"queued\":true}"));
        server.start();
        PhotoProvider provider = new PhotoProvider();
        ProviderInfo info = new ProviderInfo();
        info.authority = "manual.photos";
        provider.attachInfo(RuntimeEnvironment.getApplication(), info);
        provider.file = temporary.newFile("manual.jpg");
        Files.write(provider.file.toPath(), "photo".getBytes(StandardCharsets.UTF_8));
        ShadowContentResolver.registerProviderInternal("manual.photos", provider);
        ArchiveApi api = new ArchiveApi(server.url("/").toString().replaceAll("/$", ""), "",
            new OkHttpClient());
        api.login();
        int[] result = ManualUpload.upload(RuntimeEnvironment.getApplication(),
            java.util.Arrays.asList(Uri.parse("content://manual.photos/1"),
                Uri.parse("content://manual.photos/2"), Uri.parse("content://manual.photos/missing")),
            api, "Tester");
        assertArrayEquals(new int[] {2, 0, 1}, result);
        assertEquals("/canalave/api/login", server.takeRequest(5, TimeUnit.SECONDS).getPath());
        assertEquals("/canalave/mobile/status", server.takeRequest(5, TimeUnit.SECONDS).getPath());
        assertEquals("/canalave/mobile/status", server.takeRequest(5, TimeUnit.SECONDS).getPath());
        RecordedRequest upload = server.takeRequest(5, TimeUnit.SECONDS);
        assertEquals("/canalave/mobile/upload", upload.getPath());
        assertEquals("cGhvdG9zLnRneg==", upload.getHeader("X-Filename"));
        try (org.apache.commons.compress.archivers.tar.TarArchiveInputStream archive =
            new org.apache.commons.compress.archivers.tar.TarArchiveInputStream(
                new java.util.zip.GZIPInputStream(upload.getBody().inputStream()))) {
          assertEquals("photo.jpg", archive.getNextEntry().getName());
          assertArrayEquals("photo".getBytes(StandardCharsets.UTF_8), archive.readAllBytes());
          assertEquals("photo.jpg", archive.getNextEntry().getName());
          assertArrayEquals("photo".getBytes(StandardCharsets.UTF_8), archive.readAllBytes());
          assertNull(archive.getNextEntry());
        }
    }
  }
}
