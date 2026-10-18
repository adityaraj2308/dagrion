package io.dagrion;

import static io.dagrion.Model.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class DomainTest {
  private TaskDefinition t(String key, String... deps) {
    return new TaskDefinition(key, "TestTask", List.of(deps), new RetryPolicy(4, 1000, 2, 5000), 60);
  }

  @Test
  void validatesDiamondAndIndependentBranches() {
    assertDoesNotThrow(() -> Dag.validate(List.of(t("a"), t("b"), t("c", "a", "b"), t("d", "c"))));
  }

  @Test
  void rejectsCycles() {
    assertThrows(
        IllegalArgumentException.class, () -> Dag.validate(List.of(t("a", "b"), t("b", "a"))));
    assertThrows(IllegalArgumentException.class, () -> Dag.validate(List.of(t("a", "a"))));
  }

  @Test
  void rejectsUnknownAndDuplicateDependencies() {
    assertThrows(IllegalArgumentException.class, () -> Dag.validate(List.of(t("a", "missing"))));
    assertThrows(
        IllegalArgumentException.class, () -> Dag.validate(List.of(t("a"), t("b", "a", "a"))));
  }

  @Test
  void rejectsDuplicateKeys() {
    assertThrows(IllegalArgumentException.class, () -> Dag.validate(List.of(t("a"), t("a"))));
  }

  @Test
  void dependenciesRequireAllParents() {
    assertFalse(Dag.ready(List.of("a", "b"), Set.of("a")));
    assertTrue(Dag.ready(List.of("a", "b"), Set.of("a", "b")));
    assertTrue(Dag.ready(List.of(), Set.of()));
  }

  @Test
  void retryCalculationCapsExponent() {
    var p = new RetryPolicy(20, 1000, 2, 5000);
    assertEquals(1000, p.delay(1));
    assertEquals(2000, p.delay(2));
    assertEquals(4000, p.delay(3));
    assertEquals(5000, p.delay(20));
  }

  @Test
  void legalTransitionsAndImmutableTerminalStates() {
    assertDoesNotThrow(() -> TaskState.PENDING.require(TaskState.READY));
    assertDoesNotThrow(() -> TaskState.RUNNING.require(TaskState.FAILED));
    assertDoesNotThrow(() -> TaskState.TIMED_OUT.require(TaskState.RETRY_WAIT));
    assertThrows(IllegalStateException.class, () -> TaskState.PENDING.require(TaskState.SUCCEEDED));
    for (var terminal : List.of(TaskState.SUCCEEDED, TaskState.CANCELLED, TaskState.DEAD_LETTERED))
      for (var next : TaskState.values())
        assertThrows(IllegalStateException.class, () -> terminal.require(next));
  }
}
