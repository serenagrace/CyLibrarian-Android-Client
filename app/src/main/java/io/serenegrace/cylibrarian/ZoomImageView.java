package io.serenegrace.cylibrarian;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.ViewConfiguration;
import android.widget.ImageView;
import java.util.function.IntConsumer;

final class ZoomImageView extends ImageView {
  private final ScaleGestureDetector scaleDetector;
  private final GestureDetector tapDetector;
  private final Matrix transform = new Matrix();
  private float zoom = 1, centerX, centerY;
  private float lastX, lastY;
  private float downScreenX, downScreenY;
  private int activePointer = -1;
  private boolean scaledGesture, scaling, draggingSwipe;
  private IntConsumer swipe;
  private Runnable imageReady;

  ZoomImageView(Context context) {
    super(context);
    setScaleType(ScaleType.MATRIX);
    scaleDetector = new ScaleGestureDetector(context,
        new ScaleGestureDetector.SimpleOnScaleGestureListener() {
          @Override public boolean onScaleBegin(ScaleGestureDetector detector) {
            scaling = true;
            scaledGesture = true;
            return true;
          }

          @Override public boolean onScale(ScaleGestureDetector detector) {
            zoomAt(zoom * detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
            return true;
          }
        });
    tapDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
      @Override public boolean onDown(MotionEvent event) { return true; }
      @Override public boolean onSingleTapConfirmed(MotionEvent event) { return performClick(); }
      @Override public boolean onDoubleTap(MotionEvent event) {
        scaledGesture = true;
        zoomAt(zoom > 1.01f ? 1 : 2.5f, event.getX(), event.getY());
        return true;
      }
    });
  }

  void setSwipeListener(IntConsumer listener) {
    swipe = listener;
  }

  void setImageReadyListener(Runnable listener) {
    imageReady = listener;
  }

  @Override public void setImageDrawable(Drawable drawable) {
    super.setImageDrawable(drawable);
    if (transform != null) updateTransform();
    if (drawable != null && imageReady != null) imageReady.run();
  }

  @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
    super.onSizeChanged(width, height, oldWidth, oldHeight);
    centerX = oldWidth > 0 ? width / 2f + (centerX - oldWidth / 2f) * width / oldWidth : width / 2f;
    centerY = oldHeight > 0 ? height / 2f + (centerY - oldHeight / 2f) * height / oldHeight : height / 2f;
    updateTransform();
  }

  private void zoomAt(float value, float x, float y) {
    float next = Math.max(1, Math.min(5, value));
    float ratio = next / zoom;
    centerX = x + (centerX - x) * ratio;
    centerY = y + (centerY - y) * ratio;
    zoom = next;
    updateTransform();
  }

  private void updateTransform() {
    Drawable drawable = getDrawable();
    if (drawable == null || getWidth() == 0 || getHeight() == 0
        || drawable.getIntrinsicWidth() <= 0 || drawable.getIntrinsicHeight() <= 0) return;
    float width = drawable.getIntrinsicWidth(), height = drawable.getIntrinsicHeight();
    float scale = Math.min(getWidth() / width, getHeight() / height) * zoom;
    float scaledWidth = width * scale, scaledHeight = height * scale;
    centerX = scaledWidth <= getWidth() ? getWidth() / 2f
        : Math.max(getWidth() - scaledWidth / 2, Math.min(scaledWidth / 2, centerX));
    centerY = scaledHeight <= getHeight() ? getHeight() / 2f
        : Math.max(getHeight() - scaledHeight / 2, Math.min(scaledHeight / 2, centerY));
    transform.setScale(scale, scale);
    transform.postTranslate(centerX - scaledWidth / 2, centerY - scaledHeight / 2);
    setImageMatrix(transform);
  }

  @Override public boolean onTouchEvent(MotionEvent event) {
    int action = event.getActionMasked();
    if (action == MotionEvent.ACTION_DOWN) {
      animate().cancel();
      setTranslationX(0);
      activePointer = event.getPointerId(0);
      lastX = event.getX();
      lastY = event.getY();
      downScreenX = event.getRawX();
      downScreenY = event.getRawY();
      scaledGesture = zoom > 1.01f;
      scaling = false;
      draggingSwipe = false;
    } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
      scaledGesture = true;
      draggingSwipe = false;
      setTranslationX(0);
    }
    tapDetector.onTouchEvent(event);
    scaleDetector.onTouchEvent(event);
    if (action == MotionEvent.ACTION_MOVE) {
      int index = event.findPointerIndex(activePointer);
      if (index >= 0) {
        float x = event.getX(index), y = event.getY(index);
        if (!scaleDetector.isInProgress() && !scaling && zoom > 1) {
          centerX += x - lastX;
          centerY += y - lastY;
          updateTransform();
        } else if (swipe != null && !scaledGesture && zoom <= 1.01f
            && (draggingSwipe || (Math.abs(event.getRawX() - downScreenX) > ViewConfiguration.get(getContext()).getScaledTouchSlop()
                && Math.abs(event.getRawX() - downScreenX) > Math.abs(event.getRawY() - downScreenY) * 1.5f))) {
          draggingSwipe = true;
          setTranslationX(event.getRawX() - downScreenX);
        }
        lastX = x;
        lastY = y;
        scaling = scaleDetector.isInProgress();
      }
    } else if (action == MotionEvent.ACTION_POINTER_UP) {
      int lifted = event.getActionIndex();
      if (event.getPointerId(lifted) == activePointer) {
        int next = lifted == 0 ? 1 : 0;
        activePointer = event.getPointerId(next);
      }
      int index = event.findPointerIndex(activePointer);
      if (index >= 0) {
        lastX = event.getX(index);
        lastY = event.getY(index);
      }
      scaling = false;
    } else if (action == MotionEvent.ACTION_UP) {
      float dx = event.getRawX() - downScreenX, dy = event.getRawY() - downScreenY;
      float threshold = 64 * getResources().getDisplayMetrics().density;
      if (swipe != null && !scaledGesture && zoom <= 1.01f && Math.abs(dx) >= threshold
          && Math.abs(dx) > Math.abs(dy) * 1.5f) swipe.accept(dx < 0 ? 1 : -1);
      animate().translationX(0).setDuration(180).start();
      activePointer = -1;
      draggingSwipe = false;
    } else if (action == MotionEvent.ACTION_CANCEL) {
      activePointer = -1;
      scaling = false;
      draggingSwipe = false;
      animate().translationX(0).setDuration(180).start();
    }
    return true;
  }

  @Override public boolean performClick() {
    super.performClick();
    return true;
  }
}
