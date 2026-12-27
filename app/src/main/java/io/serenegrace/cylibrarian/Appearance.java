package io.serenegrace.cylibrarian;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.os.Build;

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
}
