package io.serenegrace.cylibrarian;

import java.util.Collection;
import java.util.Map;
import java.util.Set;

final class BrowseSelection {
  private BrowseSelection() {}

  static void applyRange(Set<String> selected, Collection<String> range) {
    int alreadySelected = 0;
    for (String id : range) if (selected.contains(id)) alreadySelected++;
    // A tie selects the range.
    if (alreadySelected * 2 > range.size()) selected.removeAll(range);
    else selected.addAll(range);
  }

  static int anchor(Map<Integer, String> loaded, Set<String> removed, int first, int last) {
    for (int position = first; position <= last; position++) {
      String id = loaded.get(position);
      if (id != null && !removed.contains(id)) return position;
    }
    int previous = loaded.keySet().stream()
        .filter(position -> position < first && !removed.contains(loaded.get(position)))
        .max(Integer::compareTo).orElse(-1);
    if (previous >= 0) return previous;
    return loaded.keySet().stream()
        .filter(position -> position > last && !removed.contains(loaded.get(position)))
        .min(Integer::compareTo).orElse(-1);
  }
}
