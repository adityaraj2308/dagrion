package io.dagrion.sdk;

import com.fasterxml.jackson.databind.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.*;
import org.slf4j.*;

/** Generic worker: handlers never interact with Kafka or the lease protocol. */
public final class Worker {
  @FunctionalInterface
  public interface Handler {
    Map<String, Object> execute(TaskContext context) throws Exception;
  }

  public static final class NonRetryableException extends Exception {
    public NonRetryableException(String message) {
      super(message);
    }
  }

  private static final Logger log = LoggerFactory.getLogger(Worker.class);
  private final Map<String, Handler> handlers = new LinkedHashMap<>();
  private final String id, base, secret, bootstrap, group;
  private final UUID session = UUID.randomUUID();
  private final int concurrency;
  private final ObjectMapper json = new ObjectMapper();
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
  private final ConcurrentMap<String, Active> active = new ConcurrentHashMap<>();
  private final AtomicBoolean running = new AtomicBoolean(true);
  private Producer<String, String> producer;
  private KafkaConsumer<String, String> consumer;

  private static final class Active {
    final JsonNode job;
    volatile Map<String, Object> result;
    volatile boolean lost;

    Active(JsonNode job) {
      this.job = job;
    }
  }

  public Worker(
      String id, String base, String secret, String bootstrap, String group, int concurrency) {
    if (concurrency < 1 || concurrency > 100)
      throw new IllegalArgumentException("Concurrency must be 1-100");
    this.id = id;
    this.base = base;
    this.secret = secret;
    this.bootstrap = bootstrap;
    this.group = group;
    this.concurrency = concurrency;
  }

  public Worker handler(String type, Handler handler) {
    if (!type.matches("[A-Za-z0-9_-]{1,80}") || handlers.putIfAbsent(type, handler) != null)
      throw new IllegalArgumentException("Invalid or duplicate task type");
    return this;
  }

  private Map<String, Object> ownership(String attempt) {
    return Map.of("workerId", id, "sessionId", session, "attemptId", attempt);
  }

  private JsonNode post(String path, Object body) throws Exception {
    var req =
        HttpRequest.newBuilder(URI.create(base + "/api/internal/workers" + path))
            .timeout(Duration.ofSeconds(3))
            .header("Content-Type", "application/json")
            .header("X-Worker-Secret", secret)
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
            .build();
    var response = http.send(req, HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() / 100 != 2)
      throw new DagrionClient.ApiException(response.statusCode(), response.body());
    return response.body().isBlank() ? json.createObjectNode() : json.readTree(response.body());
  }

  private void execute(Active task) {
    boolean success = true, retryable = true;
    String error = "";
    Map<String, Object> output = Map.of();
    try {
      output =
          handlers
              .get(task.job.path("type").asText())
              .execute(new TaskContext(task.job, () -> task.lost));
      if (output == null) output = Map.of();
      if (json.writeValueAsBytes(output).length > 65536)
        throw new NonRetryableException("Output exceeds 64 KiB");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      success = false;
      error = "Worker interrupted";
    } catch (Exception e) {
      success = false;
      output = Map.of();
      retryable = !(e instanceof NonRetryableException);
      error = String.valueOf(e.getMessage());
      error = error.substring(0, Math.min(error.length(), 4000));
      log.warn(
          "Handler failed type={} attempt={}",
          task.job.path("type").asText(),
          task.job.path("attemptId").asText(),
          e);
    }
    task.result =
        Map.of(
            "attemptId",
            task.job.path("attemptId").asText(),
            "workerId",
            id,
            "sessionId",
            session,
            "success",
            success,
            "retryable",
            retryable,
            "output",
            output,
            "error",
            error);
    // Publish immediately after execution. Capacity and leases remain held until
    // the authoritative receipt in heartbeat(); its retry path remains unchanged.
    try {
      producer.send(new ProducerRecord<>(
          "dagrion.results", task.job.path("taskRunId").asText(),
          json.writeValueAsString(task.result)),
          (metadata, failure) -> {
            if (failure != null) log.warn("Immediate result publish failed; maintenance will retry", failure);
          });
    } catch (Exception failure) {
      log.warn("Immediate result publish failed; maintenance will retry", failure);
    }
  }

  private void heartbeat() {
    try {
      post("/" + id + "/heartbeat", Map.of("sessionId", session));
    } catch (Exception e) {
      log.warn("Worker heartbeat unavailable", e);
      return;
    }
    for (var entry : active.entrySet()) {
      String attempt = entry.getKey();
      Active task = entry.getValue();
      try {
        // Receipt is authoritative. Publishing to Kafka alone does not release capacity/lease.
        if (task.result != null
            && post("/receipt", ownership(attempt)).path("terminal").asBoolean()) {
          active.remove(attempt);
          continue;
        }
        boolean valid = post("/renew", ownership(attempt)).path("accepted").asBoolean();
        if (!valid) {
          task.lost = true;
          if (task.result != null) active.remove(attempt);
          continue;
        }
        if (task.result != null)
          producer
              .send(
                  new ProducerRecord<>(
                      "dagrion.results",
                      task.job.path("taskRunId").asText(),
                      json.writeValueAsString(task.result)))
              .get(3, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        log.warn("Lease maintenance interrupted", e);
        return;
      } catch (Exception e) {
        log.warn("Lease/result maintenance failed; will retry attempt={}", attempt, e);
      }
    }
  }

  public void run() throws Exception {
    if (handlers.isEmpty()) throw new IllegalStateException("Register at least one handler");
    post(
        "/register",
        Map.of("workerId", id, "supportedTypes", handlers.keySet(), "sessionId", session));
    Properties config = new Properties();
    config.put("bootstrap.servers", bootstrap);
    config.put("group.id", group);
    config.put("key.deserializer", StringDeserializer.class.getName());
    config.put("value.deserializer", StringDeserializer.class.getName());
    config.put("enable.auto.commit", "false");
    config.put("auto.offset.reset", "earliest");
    config.put("max.poll.records", "1");
    consumer = new KafkaConsumer<>(config);
    Properties send = new Properties();
    send.put("bootstrap.servers", bootstrap);
    send.put("acks", "all");
    send.put("enable.idempotence", "true");
    send.put("key.serializer", StringSerializer.class.getName());
    send.put("value.serializer", StringSerializer.class.getName());
    try {
      producer = new KafkaProducer<>(send);
    } catch (RuntimeException e) {
      consumer.close(Duration.ofSeconds(3));
      http.close();
      throw e;
    }
    var jobs = Executors.newFixedThreadPool(concurrency);
    var maintenance = Executors.newSingleThreadScheduledExecutor();
    var stopped = new CountDownLatch(1);
    Runtime.getRuntime()
        .addShutdownHook(
            new Thread(
                () -> {
                  running.set(false);
                  consumer.wakeup();
                  try {
                    stopped.await(33, TimeUnit.SECONDS);
                  } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                  }
                }));
    maintenance.scheduleWithFixedDelay(this::heartbeat, 0, 3, TimeUnit.SECONDS);
    consumer.subscribe(handlers.keySet().stream().map(t -> "dagrion.tasks." + t).toList());
    try {
      while (running.get()) {
        if (active.size() >= concurrency) consumer.pause(consumer.assignment());
        else consumer.resume(consumer.assignment());
        for (var record : consumer.poll(Duration.ofMillis(200))) {
          if (active.size() >= concurrency) {
            consumer.seek(
                new org.apache.kafka.common.TopicPartition(record.topic(), record.partition()),
                record.offset());
            continue;
          }
          JsonNode job = json.readTree(record.value());
          String attempt = job.path("attemptId").asText();
          if (post("/claim", ownership(attempt)).path("accepted").asBoolean()) {
            Active task = new Active(job);
            active.put(attempt, task);
            jobs.submit(() -> execute(task));
          }
          consumer.commitSync();
        }
      }
    } catch (WakeupException e) {
      if (running.get()) throw e;
    } finally {
      jobs.shutdown();
      long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
      try {
        while (!active.isEmpty() && System.nanoTime() < end) Thread.sleep(100);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        log.warn("Worker shutdown interrupted", e);
      }
      active.values().forEach(task -> task.lost = true);
      jobs.shutdownNow();
      maintenance.shutdownNow();
      try {
        post("/" + id + "/offline", Map.of("sessionId", session));
      } catch (Exception e) {
        log.warn("Offline report failed", e);
      }
      try {
        consumer.close(Duration.ofSeconds(3));
      } finally {
        try {
          producer.close(Duration.ofSeconds(3));
        } finally {
          http.shutdownNow();
          stopped.countDown();
        }
      }
    }
  }
}
