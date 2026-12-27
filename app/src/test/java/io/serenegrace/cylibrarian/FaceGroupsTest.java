package io.serenegrace.cylibrarian;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class FaceGroupsTest {
  private View find(View view, String text) {
    if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return view;
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        View result = find(group.getChildAt(i), text);
        if (result != null) return result;
      }
    }
    return null;
  }

  private View waitFor(View root, String text) throws Exception {
    for (int i = 0; i < 500; i++) {
      shadowOf(Looper.getMainLooper()).idle();
      View view = find(root, text);
      if (view != null) return view;
      Thread.sleep(10);
    }
    fail("Did not find " + text);
    return null;
  }

  @Test
  public void mergeControlsSubmitSelectedPersonGroups() throws Exception {
    AtomicBoolean merged = new AtomicBoolean();
    try (MockWebServer server = new MockWebServer()) {
      server.setDispatcher(new Dispatcher() {
        @Override public MockResponse dispatch(RecordedRequest request) {
          String path = request.getPath();
          if (path.equals("/canalave/api/login"))
            return new MockResponse().setResponseCode(204)
                .addHeader("Set-Cookie", "__Secure-canalave=test; Path=/canalave; Secure");
          if (path.equals("/canalave/api/face-groups"))
            return new MockResponse().setBody("{\"faces\":["
                + "{\"person_id\":\"11111111-1111-1111-1111-111111111111\","
                + "\"person_name\":null,\"group_count\":3},"
                + "{\"person_id\":\"22222222-2222-2222-2222-222222222222\","
                + "\"person_name\":\"Example\",\"group_count\":2}],\"more\":false}");
          if (path.equals("/canalave/api/face-merge")) {
            try {
              org.json.JSONObject body = new org.json.JSONObject(request.getBody().readUtf8());
              merged.set(body.getString("source_id").startsWith("11111111")
                  && body.getString("target_id").startsWith("22222222"));
            } catch (Exception ignored) {
            }
            return new MockResponse().setBody("{\"found\":true}");
          }
          return new MockResponse().setBody("{\"items\":[],\"more\":false,\"total\":0}");
        }
      });
      server.start();
      Settings settings = new Settings(RuntimeEnvironment.getApplication());
      settings.prefs.edit().clear()
          .putString("origin", server.url("/").toString().replaceAll("/$", ""))
          .putString("contributor", "Tester").commit();
      MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
      try {
        activity.showPage("Photos / Faces");
        View root = activity.findViewById(android.R.id.content);
        assertNotNull(waitFor(root, "Unnamed person 11111111 - 3 face(s)"));
        waitFor(root, "Merge into another person").performClick();
        waitFor(root, "Merge into this person").performClick();
        AlertDialog dialog = (AlertDialog) ShadowAlertDialog.getLatestAlertDialog();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        for (int i = 0; i < 500 && !merged.get(); i++) {
          shadowOf(Looper.getMainLooper()).idle();
          Thread.sleep(10);
        }
        assertTrue(merged.get());
      } finally {
        activity.finish();
        settings.prefs.edit().clear().commit();
      }
    }
  }
}
