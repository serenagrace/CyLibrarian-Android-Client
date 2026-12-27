package io.serenegrace.cylibrarian;

import android.content.Context;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;

final class ZoomImageView extends ImageView {
  private final ScaleGestureDetector scaleDetector;
  private float zoom = 1;
  private float lastX, lastY;

  ZoomImageView(Context context) {
    super(context);
    setScaleType(ScaleType.FIT_CENTER);
    scaleDetector = new ScaleGestureDetector(context,
        new ScaleGestureDetector.SimpleOnScaleGestureListener() {
          @Override public boolean onScale(ScaleGestureDetector detector) {
            zoom = Math.max(1, Math.min(5, zoom * detector.getScaleFactor()));
            setScaleX(zoom);
            setScaleY(zoom);
            constrain();
            return true;
          }
        });
  }

  private void constrain() {
    float x = getWidth() * (zoom - 1) / 2;
    float y = getHeight() * (zoom - 1) / 2;
    setTranslationX(Math.max(-x, Math.min(x, getTranslationX())));
    setTranslationY(Math.max(-y, Math.min(y, getTranslationY())));
  }

  @Override public boolean onTouchEvent(MotionEvent event) {
    scaleDetector.onTouchEvent(event);
    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
      lastX = event.getX();
      lastY = event.getY();
      return true;
    }
    if (event.getActionMasked() == MotionEvent.ACTION_MOVE && !scaleDetector.isInProgress()) {
      setTranslationX(getTranslationX() + (event.getX() - lastX) * zoom);
      setTranslationY(getTranslationY() + (event.getY() - lastY) * zoom);
      constrain();
      lastX = event.getX();
      lastY = event.getY();
    }
    if (event.getActionMasked() == MotionEvent.ACTION_UP) performClick();
    return true;
  }

  @Override public boolean performClick() {
    super.performClick();
    return true;
  }
}
