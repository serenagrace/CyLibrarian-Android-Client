package io.serenegrace.cylibrarian;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

final class Appearance {
  private Appearance() {}

  static void applyAccent(Activity activity) {
    boolean system = "system".equals(new Settings(activity).prefs.getString("accent", "canalave"));
    activity.getTheme().applyStyle(
        system ? R.style.CanalaveSystemAccent : R.style.CanalaveAccent, true);
  }

  static int toolbarColor(Context context) {
    if ("system".equals(new Settings(context).prefs.getString("accent", "canalave"))
        && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      return context.getColor(android.R.color.system_accent1_800);
    }
    return Color.rgb(29, 44, 64);
  }

  static View addToolbarStatusBar(Activity activity, FrameLayout root) {
    int color = toolbarColor(activity);
    activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
    activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
    activity.getWindow().setStatusBarColor(color);
    activity.getWindow().getDecorView().setSystemUiVisibility(
        activity.getWindow().getDecorView().getSystemUiVisibility()
            & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
      activity.getWindow().setStatusBarContrastEnforced(false);
    View background = new View(activity);
    background.setBackgroundColor(color);
    root.addView(background, new FrameLayout.LayoutParams(-1, 0, Gravity.TOP));
    return background;
  }

  static void setStatusBarHeight(View background, int height) {
    if (background.getLayoutParams().height != height) {
      android.view.ViewGroup.LayoutParams params = background.getLayoutParams();
      params.height = height;
      background.setLayoutParams(params);
    }
  }
}
