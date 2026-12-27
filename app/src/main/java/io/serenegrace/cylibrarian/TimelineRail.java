package io.serenegrace.cylibrarian;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import java.util.function.IntConsumer;
import org.json.JSONArray;
import org.json.JSONObject;

final class TimelineRail extends View {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final float density;
  private final IntConsumer select;
  private JSONArray years = new JSONArray();
  private int total;
  private int position;
  private String date = "";
  private boolean dragging;
  private int pointerId = MotionEvent.INVALID_POINTER_ID;

  TimelineRail(Context context, IntConsumer select) {
    super(context);
    this.select = select;
    density = getResources().getDisplayMetrics().density;
    setContentDescription("Drag to scroll through photos by date");
    setFocusable(true);
  }

  void update(JSONArray years, int total, int position, String date) {
    this.years = years == null ? new JSONArray() : years;
    this.total = total;
    this.position = position;
    this.date = date == null ? "" : date;
    invalidate();
  }

  boolean dragging() {
    return dragging;
  }

  private void label(Canvas canvas, String text, float x, float y, boolean active) {
    paint.setTextSize((active ? 12 : 11) * density);
    float width = paint.measureText(text) + 12 * density;
    float height = (active ? 26 : 20) * density;
    RectF rect = new RectF(x - width, y - height / 2, x, y + height / 2);
    paint.setColor(active ? 0xed343038 : 0xe820191f);
    canvas.drawRoundRect(rect, height / 2, height / 2, paint);
    paint.setColor(Color.WHITE);
    canvas.drawText(text, rect.left + 6 * density,
        y - (paint.ascent() + paint.descent()) / 2, paint);
  }

  private float handleY() {
    float top = 24 * density;
    float length = Math.max(1, getHeight() - 48 * density);
    return top + length * Math.max(0, Math.min(position, total - 1)) / Math.max(1, total - 1);
  }

  @Override
  protected void onDraw(Canvas canvas) {
    super.onDraw(canvas);
    if (total <= 0) return;
    float top = 24 * density;
    float length = Math.max(1, getHeight() - 48 * density);
    if (dragging) {
      float last = -100 * density;
      int offset = 0;
      for (int i = 0; i < years.length(); i++) {
        JSONObject year = years.optJSONObject(i);
        if (year == null) continue;
        float y = top + length * offset / Math.max(1, total - 1);
        if (y - last >= 30 * density) {
          label(canvas, year.optString("year", ""), getWidth() - 34 * density, y, false);
          last = y;
        }
        offset += year.optInt("count");
      }
    }
    float current = handleY();
    String month = date.length() >= 7 ? date.substring(0, 7) : date;
    if (!month.isEmpty()) label(canvas, month, getWidth() - 35 * density, current, true);
    paint.setColor(0xeD343038);
    canvas.drawCircle(getWidth() - 16 * density, current, 16 * density, paint);
    paint.setColor(Color.WHITE);
    canvas.drawText("=", getWidth() - 20 * density, current + 4 * density, paint);
  }

  @Override
  public boolean onTouchEvent(MotionEvent event) {
    if (total <= 0) return false;
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        float x = event.getX() - (getWidth() - 16 * density);
        float y = event.getY() - handleY();
        if (x * x + y * y > 256 * density * density) return false;
        dragging = true;
        pointerId = event.getPointerId(0);
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        invalidate();
        return true;
      case MotionEvent.ACTION_MOVE:
        if (!dragging) return false;
        int pointer = event.findPointerIndex(pointerId);
        if (pointer < 0) return true;
        float fraction = (event.getY(pointer) - 24 * density)
            / Math.max(1, getHeight() - 48 * density);
        select.accept((int) (Math.max(0, Math.min(1, fraction)) * (total - 1)));
        return true;
      case MotionEvent.ACTION_POINTER_DOWN:
        return dragging;
      case MotionEvent.ACTION_POINTER_UP:
        if (dragging && event.getPointerId(event.getActionIndex()) == pointerId) {
          endDrag();
        }
        return true;
      case MotionEvent.ACTION_UP:
        if (!dragging) return false;
        endDrag();
        performClick();
        return true;
      case MotionEvent.ACTION_CANCEL:
        if (!dragging) return false;
        endDrag();
        return true;
      default:
        return false;
    }
  }

  private void endDrag() {
    dragging = false;
    pointerId = MotionEvent.INVALID_POINTER_ID;
    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
    invalidate();
  }

  @Override
  public boolean performClick() {
    super.performClick();
    return true;
  }
}
