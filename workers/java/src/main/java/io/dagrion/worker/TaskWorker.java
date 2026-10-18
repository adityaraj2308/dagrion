package io.dagrion.worker;

import io.dagrion.sdk.Worker;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** A real stateless text hashing handler. Add your application handlers through the SDK. */
public class TaskWorker {
  public static void main(String[] args) throws Exception {
    var env=System.getenv();
    Worker worker=new Worker(env.getOrDefault("WORKER_ID","java-"+UUID.randomUUID()),
        env.getOrDefault("BACKEND_URL","http://localhost:8080"),Objects.requireNonNull(env.get("WORKER_SECRET")),
        env.getOrDefault("KAFKA_BOOTSTRAP","localhost:9092"),"dagrion-text-workers-v1",
        Integer.parseInt(env.getOrDefault("WORKER_CONCURRENCY","4")));
    worker.handler("Sha256Text",context->{
      if(!context.input().path("text").isTextual()) throw new Worker.NonRetryableException("Input must contain a text string");
      context.checkLease();
      return Map.of("sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
          .digest(context.input().get("text").asText().getBytes(StandardCharsets.UTF_8))));
    });
    worker.run();
  }
}
