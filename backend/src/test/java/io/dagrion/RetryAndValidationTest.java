package io.dagrion;

import static io.dagrion.Model.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class RetryAndValidationTest {
  @Test
  void jitterNeverExceedsCapAndHasUsefulSpread() {
    var policy = new RetryPolicy(20, 1000, 2, 5000, 0.5);
    assertEquals(5000, policy.delay(20, 0));
    assertEquals(2500, policy.delay(20, 1));
    assertEquals(3750, policy.delay(20, 0.5));
  }

  @Test
  void zeroJitterIsDeterministic() {
    var policy = new RetryPolicy(3, 1000, 2, 4000, 0.0);
    assertEquals(policy.delay(2, 0), policy.delay(2, 1));
  }

  @Test
  void jitterRejectsInvalidRandomSource() {
    var policy = new RetryPolicy(3, 1000, 2, 4000);
    assertThrows(IllegalArgumentException.class, () -> policy.delay(1, Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> policy.delay(1, -0.1));
  }

  @Test
  void hugeBackoffIsCappedWithoutOverflow() {
    assertEquals(86400000, new RetryPolicy(20, 1000, 100, 86400000).delay(20));
  }

  @Test
  void unorderedDagStillValidates() {
    var p = new RetryPolicy(3, 100, 2, 1000);
    assertDoesNotThrow(
        () ->
            Dag.validate(
                List.of(
                    new TaskDefinition("b", "Arbitrary", List.of("a"), p, 60),
                    new TaskDefinition("a", "Custom", List.of(), p, 60))));
  }

  @Test
  void impossibleRetryWindowRejected() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            Dag.validate(
                List.of(
                    new TaskDefinition(
                        "a", "Custom", List.of(), new RetryPolicy(3, 1000, 2, 100), 60))));
  }

  @Test
  void failedAttemptsCanRetryButSuccessCannot() {
    assertDoesNotThrow(() -> TaskState.FAILED.require(TaskState.RETRY_WAIT));
    assertThrows(IllegalStateException.class, () -> TaskState.SUCCEEDED.require(TaskState.READY));
  }

  @Test
  void canonicalJsonSortsNestedInputKeys() {
    var json = new Json(new com.fasterxml.jackson.databind.ObjectMapper());
    Map<String, Object> left = new LinkedHashMap<>();
    left.put("b", 2);
    left.put("a", 1);
    assertEquals(
        json.write(Map.of("nested", left)), json.write(Map.of("nested", Map.of("a", 1, "b", 2))));
  }

  @Test
  void defaultSchedulingLimitsRemainBounded() {
    var start = new StartRequest(UUID.randomUUID(), Map.of());
    assertEquals(16, start.concurrency());
    assertEquals(3600, start.timeout());
  }
}
