package io.dagrion.worker;

import io.dagrion.sdk.Worker;
import java.util.*;

/** Explicit fault/benchmark fixture; excluded from the normal worker JAR. */
public class VerificationWorker {
  public static void main(String[] args) throws Exception {
    var env = System.getenv();
    Worker worker =
        new Worker(
            env.getOrDefault("WORKER_ID", "java-" + UUID.randomUUID()),
            env.getOrDefault("BACKEND_URL", "http://localhost:8080"),
            Objects.requireNonNull(env.get("WORKER_SECRET")),
            env.getOrDefault("KAFKA_BOOTSTRAP", "localhost:9092"),
            "dagrion-verification-workers-v1",
            Integer.parseInt(env.getOrDefault("WORKER_CONCURRENCY", "4")));
    for (String type :
        List.of(
            "TestRootA",
            "TestRootB",
            "TestJoin",
            "TestFollowup",
            "TestFinish",
            "BenchmarkTask")) {
      worker.handler(
          type,
          context -> {
            Thread.sleep(
                Math.max(0, Math.min(120000, context.input().path("delayMs").asLong(2000))));
            context.checkLease();
            if (type.equals("TestRootA")
                && (context.input().path("alwaysFail").asBoolean()
                    || context.input().path("failOnce").asBoolean() && context.attempt() == 1)) {
              throw new IllegalStateException("Injected retryable failure");
            }
            return Map.of("task", type, "effectId", context.idempotencyKey(), "simulated", true);
          });
    }
    worker.run();
  }
}
