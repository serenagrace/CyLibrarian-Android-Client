package io.serenegrace.cylibrarian;

import static org.junit.Assert.*;

import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.tls.HandshakeCertificates;
import okhttp3.tls.HeldCertificate;
import okio.Buffer;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class CertificateDownloadTest {
  private String digest(byte[] bytes) throws Exception {
    StringBuilder result = new StringBuilder();
    for (byte value : MessageDigest.getInstance("SHA-256").digest(bytes))
      result.append(String.format(Locale.ROOT, "%02x", value & 0xff));
    return result.toString();
  }

  private void exercise(boolean matching, boolean wrongHost, boolean expired,
      boolean redirect, boolean rotated) throws Exception {
    HeldCertificate.Builder builder = new HeldCertificate.Builder()
        .certificateAuthority(0).addSubjectAlternativeName(wrongHost ? "wrong.example" : "localhost");
    if (expired) builder.validityInterval(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(3),
        System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1));
    HeldCertificate certificate = builder.build();
    byte[] der = certificate.certificate().getEncoded();
    byte[] returned = rotated ? new HeldCertificate.Builder().certificateAuthority(0).build()
        .certificate().getEncoded() : der;
    HandshakeCertificates tls = new HandshakeCertificates.Builder().heldCertificate(certificate).build();
    try (MockWebServer publicServer = new MockWebServer(); MockWebServer privateServer = new MockWebServer()) {
      privateServer.useHttps(tls.sslSocketFactory(), false);
      publicServer.enqueue(redirect
          ? new MockResponse().setResponseCode(302).addHeader("Location", "https://example.com/")
          : new MockResponse().setBody("{\"sha256\":\""
              + (matching ? digest(der) : "00".repeat(32)) + "\"}"));
      privateServer.enqueue(new MockResponse().setBody(new Buffer().write(returned)));
      publicServer.start();
      privateServer.start();
      OkHttpClient client = new OkHttpClient.Builder().followRedirects(false)
          .followSslRedirects(false).build();
      String origin = privateServer.url("/").toString().replaceAll("/$", "");
      if (matching && !wrongHost && !expired && !redirect && !rotated) {
        assertArrayEquals(der, CertificateDownload.download(origin, client,
            publicServer.url("/fingerprint").toString()));
        assertEquals("/canalave/bootstrap/ca-certificate",
            privateServer.takeRequest(5, TimeUnit.SECONDS).getPath());
      } else {
        assertThrows(Exception.class, () -> CertificateDownload.download(
            origin, client, publicServer.url("/fingerprint").toString()));
      }
    }
  }

  @Test public void verifiesPinnedCertificateAndRejectsMismatches() throws Exception {
    exercise(true, false, false, false, false);
    exercise(false, false, false, false, false);
    exercise(true, false, false, false, true);
  }

  @Test public void rejectsWrongHostnameExpiredCertificateAndRedirect() throws Exception {
    exercise(true, true, false, false, false);
    exercise(true, false, true, false, false);
    exercise(true, false, false, true, false);
  }
}
