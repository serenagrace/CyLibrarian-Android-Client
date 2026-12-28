package io.serenegrace.cylibrarian;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.view.MotionEvent;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ZoomImageViewTest {
  private static void touch(ZoomImageView view, long down, long time, int action, float x, float y) {
    MotionEvent event = MotionEvent.obtain(down, time, action, x, y, 0);
    view.onTouchEvent(event);
    event.recycle();
  }

  private static float scale(ZoomImageView view) {
    float[] values = new float[9];
    view.getImageMatrix().getValues(values);
    return values[Matrix.MSCALE_X];
  }

  private static void twoPointers(ZoomImageView view, long time, int action, float first, float second) {
    MotionEvent.PointerProperties a = new MotionEvent.PointerProperties();
    a.id = 0;
    a.toolType = MotionEvent.TOOL_TYPE_FINGER;
    MotionEvent.PointerProperties b = new MotionEvent.PointerProperties();
    b.id = 1;
    b.toolType = MotionEvent.TOOL_TYPE_FINGER;
    MotionEvent.PointerCoords x = new MotionEvent.PointerCoords();
    x.x = first; x.y = 200; x.pressure = 1; x.size = 1;
    MotionEvent.PointerCoords y = new MotionEvent.PointerCoords();
    y.x = second; y.y = 200; y.pressure = 1; y.size = 1;
    MotionEvent event = MotionEvent.obtain(1000, time, action, 2,
        new MotionEvent.PointerProperties[] {a, b}, new MotionEvent.PointerCoords[] {x, y},
        0, 0, 1, 1, 0, 0, 0, 0);
    view.onTouchEvent(event);
    event.recycle();
  }

  @Test public void liftingPinchPointerDoesNotJumpOrSwipe() {
    Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
    ZoomImageView view = new ZoomImageView(activity);
    view.layout(0, 0, 400, 400);
    view.setImageBitmap(Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888));
    List<Integer> swipes = new ArrayList<>();
    view.setSwipeListener(swipes::add);
    float fit = scale(view);
    touch(view, 1000, 1000, MotionEvent.ACTION_DOWN, 120, 200);
    twoPointers(view, 1020, MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), 120, 280);
    twoPointers(view, 1040, MotionEvent.ACTION_MOVE, 80, 320);
    twoPointers(view, 1060, MotionEvent.ACTION_MOVE, 50, 350);
    assertTrue(scale(view) > fit);
    twoPointers(view, 1080, MotionEvent.ACTION_POINTER_UP | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), 50, 350);
    float[] before = new float[9];
    view.getImageMatrix().getValues(before);
    touch(view, 1000, 1100, MotionEvent.ACTION_MOVE, 50, 200);
    float[] after = new float[9];
    view.getImageMatrix().getValues(after);
    assertEquals(before[Matrix.MTRANS_X], after[Matrix.MTRANS_X], 0.001f);
    assertEquals(before[Matrix.MTRANS_Y], after[Matrix.MTRANS_Y], 0.001f);
    touch(view, 1000, 1120, MotionEvent.ACTION_UP, 50, 200);
    assertTrue(swipes.isEmpty());
  }

  @Test public void swipeOnlyAtFitAndDoubleTapTogglesZoom() {
    Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
    ZoomImageView view = new ZoomImageView(activity);
    view.layout(0, 0, 400, 400);
    view.setImageBitmap(Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888));
    List<Integer> swipes = new ArrayList<>();
    view.setSwipeListener(swipes::add);
    touch(view, 1000, 1000, MotionEvent.ACTION_DOWN, 350, 200);
    touch(view, 1000, 1100, MotionEvent.ACTION_UP, 40, 200);
    assertEquals(java.util.Arrays.asList(1), swipes);
    float fit = scale(view);
    touch(view, 2000, 2000, MotionEvent.ACTION_DOWN, 180, 180);
    touch(view, 2000, 2030, MotionEvent.ACTION_UP, 180, 180);
    touch(view, 2100, 2100, MotionEvent.ACTION_DOWN, 180, 180);
    touch(view, 2100, 2130, MotionEvent.ACTION_UP, 180, 180);
    assertTrue(scale(view) > fit * 2);
    touch(view, 3000, 3000, MotionEvent.ACTION_DOWN, 350, 200);
    touch(view, 3000, 3100, MotionEvent.ACTION_MOVE, 40, 200);
    touch(view, 3000, 3150, MotionEvent.ACTION_UP, 40, 200);
    assertEquals(1, swipes.size());
    touch(view, 4000, 4000, MotionEvent.ACTION_DOWN, 180, 180);
    touch(view, 4000, 4030, MotionEvent.ACTION_UP, 180, 180);
    touch(view, 4100, 4100, MotionEvent.ACTION_DOWN, 180, 180);
    touch(view, 4100, 4130, MotionEvent.ACTION_UP, 180, 180);
    assertEquals(fit, scale(view), 0.001f);
  }

  @Test public void swipeFollowsFingerAndCanBeReversed() {
    Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
    ZoomImageView view = new ZoomImageView(activity);
    view.layout(0, 0, 400, 400);
    view.setImageBitmap(Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888));
    List<Integer> swipes = new ArrayList<>();
    view.setSwipeListener(swipes::add);
    touch(view, 1000, 1000, MotionEvent.ACTION_DOWN, 300, 200);
    touch(view, 1000, 1020, MotionEvent.ACTION_MOVE, 180, 200);
    assertEquals(-120f, view.getTranslationX(), 0.001f);
    touch(view, 1000, 1040, MotionEvent.ACTION_MOVE, 280, 200);
    assertEquals(-20f, view.getTranslationX(), 0.001f);
    touch(view, 1000, 1060, MotionEvent.ACTION_UP, 280, 200);
    assertTrue(swipes.isEmpty());
  }
}
