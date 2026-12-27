package io.serenegrace.cylibrarian;

import java.util.Collection;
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
}
