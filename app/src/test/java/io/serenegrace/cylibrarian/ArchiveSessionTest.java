package io.serenegrace.cylibrarian;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.graphics.drawable.BitmapDrawable;
import android.os.Looper;
import android.widget.ImageView;
import java.lang.reflect.Field;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okio.Buffer;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ArchiveSessionTest {
  private static boolean hasBitmap(ImageView view) {
    return view.getDrawable() instanceof BitmapDrawable
        && ((BitmapDrawable) view.getDrawable()).getBitmap() != null;
  }

  @Test
  public void sharesPendingPreviewAndIgnoresRecycledViews() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(new MockResponse().setResponseCode(204)
          .addHeader("Set-Cookie", "__Secure-canalave=session; Path=/canalave; Secure"));
      byte[] png = Base64.getDecoder().decode(
          "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/lX8AAAAASUVORK5CYII=");
      server.enqueue(new MockResponse().setBody(new Buffer().write(png))
          .setBodyDelay(200, TimeUnit.MILLISECONDS));
      server.start();
      Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
      ArchiveSession session = new ArchiveSession(activity);
      Field apiField = ArchiveSession.class.getDeclaredField("api");
      apiField.setAccessible(true);
      String origin = server.url("/").toString().replaceAll("/$", "");
      apiField.set(session, new ArchiveApi(origin, "", new OkHttpClient()));
      try {
        ImageView recycled = new ImageView(activity);
        ImageView visible = new ImageView(activity);
        String id = "00000000-0000-0000-0000-000000000001";
        session.preview(recycled, id, false);
        session.preview(visible, id, false);
        recycled.setTag("recycled");
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        for (int attempt = 0; attempt < 100 && !hasBitmap(visible); attempt++) {
          Thread.sleep(20);
          shadowOf(Looper.getMainLooper()).idle();
        }
        assertTrue(hasBitmap(visible));
        assertFalse(hasBitmap(recycled));
        ImageView cached = new ImageView(activity);
        session.preview(cached, id, false);
        assertTrue(hasBitmap(cached));
        assertNull(server.takeRequest(300, TimeUnit.MILLISECONDS));
      } finally {
        session.close();
      }
    }
  }
}
