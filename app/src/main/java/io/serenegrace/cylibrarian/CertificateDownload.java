package io.serenegrace.cylibrarian;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.security.KeyChain;
import android.widget.Toast;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.json.JSONObject;

final class CertificateDownload {
  private static final String FINGERPRINT_URL =
      "https://serenegrace.io/api/canalave-ca-fingerprint";
  private static final String CERTIFICATE_PATH = "/canalave/bootstrap/ca-certificate";
  private final Activity activity;
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private volatile boolean closed;

  CertificateDownload(Activity activity) {
    this.activity = activity;
  }

  private static OkHttpClient client() {
    return new OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).followRedirects(false)
        .followSslRedirects(false).build();
  }

  void start(String origin) {
    if (origin == null || origin.isEmpty()) {
      toast("Save the Canalave HTTPS address first.");
      return;
    }
    toast("Checking the Canalave certificate...");
    executor.execute(() -> {
      try {
        byte[] certificate = download(origin, client(), FINGERPRINT_URL);
        onMain(() -> offerInstall(certificate));
      } catch (Exception error) {
        onMain(() -> toast("Could not verify or download the Canalave CA certificate."));
      }
    });
  }

  static byte[] download(String origin, OkHttpClient publicClient, String fingerprintUrl)
      throws Exception {
    okhttp3.HttpUrl endpoint = okhttp3.HttpUrl.get(origin);
    if (!"https".equals(endpoint.scheme()) || !endpoint.encodedPath().equals("/")
        || endpoint.query() != null || endpoint.fragment() != null
        || !endpoint.username().isEmpty() || !endpoint.password().isEmpty())
      throw new IOException("Invalid Canalave HTTPS address.");
    JSONObject response = new JSONObject(new String(
        get(publicClient, fingerprintUrl, 4096), java.nio.charset.StandardCharsets.UTF_8));
    String fingerprint = response.getString("sha256");
    if (!fingerprint.matches("[0-9a-f]{64}")) throw new IOException("Invalid CA fingerprint.");
    byte[] expected = new byte[32];
    for (int i = 0; i < expected.length; i++)
      expected[i] = (byte) Integer.parseInt(fingerprint.substring(i * 2, i * 2 + 2), 16);
    byte[] bytes;
    try {
      bytes = get(client(), origin + CERTIFICATE_PATH, 65536);
    } catch (SSLException error) {
      PinnedCaTrustManager trust = new PinnedCaTrustManager(expected);
      SSLContext tls = SSLContext.getInstance("TLS");
      tls.init(null, new TrustManager[] {trust}, null);
      OkHttpClient pinned = client().newBuilder().sslSocketFactory(tls.getSocketFactory(), trust).build();
      bytes = get(pinned, origin + CERTIFICATE_PATH, 65536);
    }
    X509Certificate certificate = parse(bytes);
    certificate.checkValidity();
    if (certificate.getBasicConstraints() < 0
        || !MessageDigest.isEqual(expected, MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()))
        || !MessageDigest.isEqual(bytes, certificate.getEncoded()))
      throw new CertificateException("Certificate does not match the trusted fingerprint.");
    return bytes;
  }

  private static byte[] get(OkHttpClient client, String url, int limit) throws IOException {
    try (Response response = client.newCall(new Request.Builder().url(url).get().build()).execute()) {
      if (!response.isSuccessful() || response.body() == null) throw new IOException("Download failed.");
      try (InputStream input = response.body().byteStream();
           ByteArrayOutputStream output = new ByteArrayOutputStream()) {
        byte[] buffer = new byte[4096];
        int count;
        while ((count = input.read(buffer)) != -1) {
          if (output.size() + count > limit) throw new IOException("Response too large.");
          output.write(buffer, 0, count);
        }
        return output.toByteArray();
      }
    }
  }

  private static X509Certificate parse(byte[] bytes) throws CertificateException {
    return (X509Certificate) CertificateFactory.getInstance("X.509")
        .generateCertificate(new ByteArrayInputStream(bytes));
  }

  private static final class PinnedCaTrustManager implements X509TrustManager {
    private final byte[] expected;

    PinnedCaTrustManager(byte[] expected) {
      this.expected = expected.clone();
    }

    @Override public void checkClientTrusted(X509Certificate[] chain, String authType)
        throws CertificateException {
      throw new CertificateException("Client certificates are not supported.");
    }

    @Override public void checkServerTrusted(X509Certificate[] chain, String authType)
        throws CertificateException {
      try {
        for (X509Certificate certificate : chain) {
          if (certificate.getBasicConstraints() < 0
              || !MessageDigest.isEqual(expected,
                  MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()))) continue;
          certificate.checkValidity();
          KeyStore roots = KeyStore.getInstance(KeyStore.getDefaultType());
          roots.load(null, null);
          roots.setCertificateEntry("canalave", certificate);
          TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
          factory.init(roots);
          for (TrustManager manager : factory.getTrustManagers()) {
            if (manager instanceof X509TrustManager) {
              ((X509TrustManager) manager).checkServerTrusted(chain, authType);
              return;
            }
          }
        }
      } catch (CertificateException error) {
        throw error;
      } catch (Exception error) {
        throw new CertificateException("Could not verify Canalave.", error);
      }
      throw new CertificateException("Canalave did not present the expected CA.");
    }

    @Override public X509Certificate[] getAcceptedIssuers() {
      return new X509Certificate[0];
    }
  }

  private void offerInstall(byte[] certificate) {
    if (Build.VERSION.SDK_INT <= 29) {
      Intent intent = KeyChain.createInstallIntent()
          .putExtra(KeyChain.EXTRA_CERTIFICATE, certificate)
          .putExtra(KeyChain.EXTRA_NAME, "Canalave CA");
      activity.startActivity(intent);
      return;
    }
    executor.execute(() -> {
      Uri uri = null;
      try {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, "Canalave-CA-" + System.currentTimeMillis() + ".crt");
        values.put(MediaStore.Downloads.MIME_TYPE, "application/x-x509-ca-cert");
        values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
        uri = activity.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("Could not save certificate.");
        try (OutputStream output = activity.getContentResolver().openOutputStream(uri)) {
          if (output == null) throw new IOException("Could not save certificate.");
          output.write(certificate);
        }
        onMain(() -> new AlertDialog.Builder(activity).setTitle("Install Canalave CA")
            .setMessage("The verified certificate was saved in Downloads. In Security settings, "
                + "choose Install a certificate, then CA certificate, and select the Canalave CA file.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open security settings", (dialog, which) -> activity.startActivity(
                new Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS))).show());
      } catch (Exception error) {
        if (uri != null) activity.getContentResolver().delete(uri, null, null);
        onMain(() -> toast("Could not save the verified certificate."));
      }
    });
  }

  private void onMain(Runnable action) {
    activity.runOnUiThread(() -> {
      if (!closed && !activity.isFinishing() && !activity.isDestroyed()) action.run();
    });
  }

  private void toast(String message) {
    Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
  }

  void close() {
    closed = true;
    executor.shutdownNow();
  }
}
