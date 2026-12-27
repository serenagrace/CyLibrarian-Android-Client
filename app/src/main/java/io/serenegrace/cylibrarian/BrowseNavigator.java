package io.serenegrace.cylibrarian;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

final class BrowseNavigator {
  private final String arguments;
  private final int total;
  private final Map<Integer, JSONObject> items = new HashMap<>();

  BrowseNavigator(String arguments, int total, String nearby) throws Exception {
    this.arguments = arguments;
    this.total = total;
    JSONArray entries = new JSONArray(nearby);
    for (int i = 0; i < entries.length(); i++) {
      JSONObject entry = entries.optJSONObject(i);
      if (entry != null) items.put(entry.optInt("position", -1), entry);
    }
  }

  synchronized JSONObject neighbor(ArchiveSession session, int position, String id, int direction)
      throws Exception {
    int target = position + direction;
    if (target < 0 || target >= total) return null;
    JSONObject anchor = items.get(position);
    if (anchor == null || !id.equals(anchor.optString("id"))) {
      fetch(session, position / 30 * 30);
      anchor = items.get(position);
    }
    if (anchor == null || !id.equals(anchor.optString("id")))
      throw new IOException("Browse results changed. Return to browse and try again.");
    if (!items.containsKey(target)) {
      fetch(session, position / 30 * 30);
      anchor = items.get(position);
      if (anchor == null || !id.equals(anchor.optString("id")))
        throw new IOException("Browse results changed. Return to browse and try again.");
      if (position / 30 != target / 30) fetch(session, target / 30 * 30);
    }
    JSONObject result = items.get(target);
    if (result == null || result.optString("id").isEmpty())
      throw new IOException("Could not load the next item.");
    items.keySet().removeIf(key -> Math.abs((long) key - target) > 150);
    return result;
  }

  private void fetch(ArchiveSession session, int offset) throws Exception {
    JSONObject request = new JSONObject(arguments).put("offset", offset).put("timeline", false);
    JSONObject result = session.call("browse", request);
    if (result.optInt("total", -1) != total)
      throw new IOException("Browse results changed. Return to browse and try again.");
    JSONArray page = result.optJSONArray("items");
    if (page == null) throw new IOException("Could not load the next item.");
    for (int i = 0; i < page.length(); i++) {
      JSONObject entry = page.optJSONObject(i);
      if (entry != null) {
        entry.put("date", MainActivity.displayDate(entry));
        items.put(offset + i, entry);
      }
    }
  }
}
