package io.serenegrace.cylibrarian;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Canvas;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowCanvas;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class TimelineRailTest {
  private static final class Fixture {
    final float density;
    final FrameLayout root;
    final TimelineRail rail;
    final List<Integer> selected = new ArrayList<>();
    final List<Integer> galleryTouches = new ArrayList<>();
    final int width, height;

    Fixture() throws Exception {
      Context context = RuntimeEnvironment.getApplication();
      density = context.getResources().getDisplayMetrics().density;
      width = Math.round(360 * density);
      height = Math.round(400 * density);
      root = new FrameLayout(context);
      View gallery = new View(context);
      gallery.setOnTouchListener((view, event) -> {
        galleryTouches.add(event.getActionMasked());
        return true;
      });
      root.addView(gallery, new FrameLayout.LayoutParams(-1, -1));
      rail = new TimelineRail(context, selected::add);
      root.addView(rail, new FrameLayout.LayoutParams(
          Math.round(132 * density), -1, Gravity.END));
      JSONArray years = new JSONArray()
          .put(new JSONObject().put("year", "2022").put("count", 30))
          .put(new JSONObject().put("year", "2023").put("count", 30))
          .put(new JSONObject().put("year", "2024").put("count", 40));
      rail.update(years, 100, 50, "2024-06-10");
      root.measure(
          View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
          View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
      root.layout(0, 0, width, height);
    }

    float handleY() {
      return 24 * density + (height - 48 * density) * 50 / 99;
    }

    void touch(int action, float x, float y) {
      MotionEvent event = MotionEvent.obtain(0, 0, action, x, y, 0);
      try {
        root.dispatchTouchEvent(event);
      } finally {
        event.recycle();
      }
    }

    List<String> labels() {
      Canvas canvas = new Canvas();
      rail.draw(canvas);
      ShadowCanvas shadow = Shadows.shadowOf(canvas);
      List<String> labels = new ArrayList<>();
      for (int i = 0; i < shadow.getTextHistoryCount(); i++)
        labels.add(shadow.getDrawnTextEvent(i).text);
      return labels;
    }
  }

  @Test
  public void imageTouchesUnderTimelinePassThroughToGallery() throws Exception {
    Fixture f = new Fixture();
    float x = f.width - 65 * f.density;
    f.touch(MotionEvent.ACTION_DOWN, x, f.handleY());
    f.touch(MotionEvent.ACTION_MOVE, x, f.handleY() + 50 * f.density);
    f.touch(MotionEvent.ACTION_UP, x, f.handleY() + 50 * f.density);
    assertEquals(3, f.galleryTouches.size());
    assertTrue(f.selected.isEmpty());
    assertFalse(f.rail.dragging());
  }

  @Test
  public void onlyHandleDragShowsYearsAndChangesTimelinePosition() throws Exception {
    Fixture f = new Fixture();
    assertTrue(f.labels().contains("2024-06"));
    assertFalse(f.labels().contains("2022"));
    float x = f.width - 16 * f.density;
    f.touch(MotionEvent.ACTION_DOWN, x, f.handleY());
    assertTrue(f.rail.dragging());
    assertTrue(f.selected.isEmpty());
    assertTrue(f.labels().contains("2022"));
    assertTrue(f.labels().contains("2023"));
    f.touch(MotionEvent.ACTION_MOVE, 0, f.height - 24 * f.density);
    assertEquals(Integer.valueOf(99), f.selected.get(f.selected.size() - 1));
    f.touch(MotionEvent.ACTION_UP, 0, f.height - 24 * f.density);
    assertFalse(f.rail.dragging());
    assertFalse(f.labels().contains("2022"));
  }

  @Test
  public void currentDateLabelIsCompactAndDragCancellationHidesYears() throws Exception {
    Fixture f = new Fixture();
    Canvas canvas = new Canvas();
    f.rail.draw(canvas);
    ShadowCanvas.RoundRectPaintHistoryEvent label =
        Shadows.shadowOf(canvas).getDrawnRoundRect(0);
    assertTrue(label.right - label.left <= 70 * f.density);
    assertTrue(label.right >= f.rail.getWidth() - 36 * f.density);
    float x = f.width - 16 * f.density;
    f.touch(MotionEvent.ACTION_DOWN, x, f.handleY());
    assertTrue(f.labels().contains("2022"));
    f.touch(MotionEvent.ACTION_CANCEL, x, f.handleY());
    assertFalse(f.rail.dragging());
    assertFalse(f.labels().contains("2022"));
    assertTrue(f.selected.isEmpty());
  }
}
