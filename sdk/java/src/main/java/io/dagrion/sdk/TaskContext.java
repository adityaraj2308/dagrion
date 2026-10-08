package io.dagrion.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.function.BooleanSupplier;

public record TaskContext(JsonNode job, BooleanSupplier leaseLost) {
  public String idempotencyKey() {
    return job.path("idempotencyKey").asText();
  }

  public JsonNode input() {
    return job.path("input");
  }

  public JsonNode dependencies() {
    return job.path("dependencies");
  }

  public int attempt() {
    return job.path("attempt").asInt();
  }

  public void checkLease() {
    if (leaseLost.getAsBoolean())
      throw new IllegalStateException("Task lease lost; stop cooperative work");
  }
}
