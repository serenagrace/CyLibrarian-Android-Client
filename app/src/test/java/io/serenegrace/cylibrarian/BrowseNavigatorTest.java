package io.serenegrace.cylibrarian;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import android.app.Activity;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class BrowseNavigatorTest {
  @Test public void fetchesNeighborAcrossPagesAndRejectsChangedAnchor() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      AtomicBoolean changed = new AtomicBoolean();
      server.setDispatcher(new Dispatcher() {
        @Override public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
          if (request.getPath().endsWith("/login")) return new MockResponse().setResponseCode(204)
              .addHeader("Set-Cookie", "__Secure-canalave=session; Path=/canalave; Secure");
          try {
            int offset = new JSONObject(request.getBody().readUtf8()).getInt("offset");
            JSONArray entries = new JSONArray();
            for (int i = offset; i < Math.min(offset + 30, 60); i++) {
              entries.put(new JSONObject().put("id", changed.get() && i == 29 ? "changed" : "item-" + i)
                  .put("date", "2025-01-01").put("date_source", "ingest"));
            }
            return new MockResponse().setBody(new JSONObject().put("total", 60).put("items", entries).toString());
          } catch (Exception error) {
            throw new AssertionError(error);
          }
        }
      });
      server.start();
      Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
      ArchiveSession session = new ArchiveSession(activity);
      Field api = ArchiveSession.class.getDeclaredField("api");
      api.setAccessible(true);
      api.set(session, new ArchiveApi(server.url("/").toString().replaceAll("/$", ""),
          "", new OkHttpClient()));
      try {
        String nearby = new JSONArray().put(new JSONObject().put("position", 29).put("id", "item-29")).toString();
        BrowseNavigator navigator = new BrowseNavigator("{}", 60, nearby);
        JSONObject next = navigator.neighbor(session, 29, "item-29", 1);
        assertEquals("item-30", next.getString("id"));
        assertEquals("No Date", next.getString("date"));
        assertNull(navigator.neighbor(session, 0, "item-0", -1));
        changed.set(true);
        BrowseNavigator stale = new BrowseNavigator("{}", 60, nearby);
        assertThrows(IOException.class, () -> stale.neighbor(session, 29, "item-29", 1));
      } finally {
        session.close();
      }
    }
  }
}
