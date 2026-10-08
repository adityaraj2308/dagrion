package io.dagrion;

import static io.dagrion.Model.*;

import java.util.*;

public final class Dag {
  private Dag() {}

  public static void validate(List<TaskDefinition> tasks) {
    Map<String, TaskDefinition> byKey = new HashMap<>();
    for (var t : tasks) {
      if (byKey.put(t.key(), t) != null) throw new IllegalArgumentException("Duplicate task key");
      if (t.retry().maxDelay() < t.retry().initialDelay()
          || !Double.isFinite(t.retry().multiplier()))
        throw new IllegalArgumentException("Invalid retry policy");
    }
    Set<String> done = new HashSet<>();
    while (done.size() < tasks.size()) {
      int before = done.size();
      for (var t : tasks) {
        if (!byKey.keySet().containsAll(t.dependsOn()))
          throw new IllegalArgumentException("Unknown dependency");
        if (new HashSet<>(t.dependsOn()).size() != t.dependsOn().size())
          throw new IllegalArgumentException("Duplicate dependency");
        if (ready(t.dependsOn(), done)) done.add(t.key());
      }
      if (before == done.size()) throw new IllegalArgumentException("Workflow contains a cycle");
    }
  }

  public static boolean ready(List<String> dependencies, Set<String> succeeded) {
    return succeeded.containsAll(dependencies);
  }
}
