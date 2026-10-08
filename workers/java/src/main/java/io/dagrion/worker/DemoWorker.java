package io.dagrion.worker;

import io.dagrion.sdk.Worker;
import java.util.*;

/** The platform SDK is generic. E-commerce handlers are only this example application. */
public class DemoWorker {
  public static void main(String[] args) throws Exception {
    var env = System.getenv();
    Worker worker =
        new Worker(
            env.getOrDefault("WORKER_ID", "java-" + UUID.randomUUID()),
            env.getOrDefault("BACKEND_URL", "http://localhost:8080"),
            Objects.requireNonNull(env.get("WORKER_SECRET")),
            env.getOrDefault("KAFKA_BOOTSTRAP", "localhost:9092"),
            "dagrion-demo-workers-v1",
            Integer.parseInt(env.getOrDefault("WORKER_CONCURRENCY", "4")));
    for (String type :
        List.of(
            "ProcessPayment",
            "ReserveInventory",
            "GenerateInvoice",
            "CreateShipment",
            "SendNotification",
            "BenchmarkTask")) {
      worker.handler(
          type,
          context -> {
            Thread.sleep(
                Math.max(0, Math.min(120000, context.input().path("delayMs").asLong(2000))));
            context.checkLease();
            if (type.equals("ProcessPayment")
                && (context.input().path("alwaysFail").asBoolean()
                    || context.input().path("failOnce").asBoolean() && context.attempt() == 1)) {
              throw new IllegalStateException("Demo transient payment failure");
            }
            return Map.of("task", type, "effectId", context.idempotencyKey(), "simulated", true);
          });
    }
    worker.run();
  }
}
