package io.dagrion.sdk;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.*;
import java.lang.reflect.*;
import java.util.*;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

class WorkerResultTest {
  // Exercise the execution boundary without a Kafka broker or a live lease server.
  @Test
  void resultPublishesImmediatelyButKeepsOwnershipForReceipt() throws Exception {
    exercise(false);
  }

  @Test
  void failedImmediateSendRetainsResultAndCapacityForMaintenanceRetry() throws Exception {
    exercise(true);
  }

  @SuppressWarnings("unchecked")
  private void exercise(boolean failedSend) throws Exception {
    Worker worker = new Worker("test", "http://localhost", "secret", "localhost:9092", "test", 1);
    worker.handler("TestTask", context -> Map.of("ok", true));
    MockProducer<String, String> producer = new MockProducer<>(true, new StringSerializer(), new StringSerializer());
    if (failedSend) producer.close();
    Field producerField = Worker.class.getDeclaredField("producer");
    producerField.setAccessible(true);
    producerField.set(worker, producer);
    Class<?> activeType = Class.forName("io.dagrion.sdk.Worker$Active");
    Constructor<?> constructor = activeType.getDeclaredConstructor(JsonNode.class);
    constructor.setAccessible(true);
    Object active = constructor.newInstance(new ObjectMapper().readTree(
        "{\"attemptId\":\"a\",\"taskRunId\":\"t\",\"type\":\"TestTask\",\"input\":{}}"));
    Field activeField = Worker.class.getDeclaredField("active");
    activeField.setAccessible(true);
    Map<String, Object> owned = (Map<String, Object>) activeField.get(worker);
    owned.put("a", active);
    try {
      Method execute = Worker.class.getDeclaredMethod("execute", activeType);
      execute.setAccessible(true);
      execute.invoke(worker, active);
      assertSame(active, owned.get("a"), "Only receipt/lease maintenance releases capacity");
      Field result = activeType.getDeclaredField("result");
      result.setAccessible(true);
      assertEquals(true, ((Map<?, ?>) result.get(active)).get("success"));
      if (!failedSend) {
        assertEquals(1, producer.history().size());
        assertEquals("dagrion.results", producer.history().getFirst().topic());
        assertEquals("t", producer.history().getFirst().key());
      }
    } finally {
      Field http = Worker.class.getDeclaredField("http");
      http.setAccessible(true);
      ((java.net.http.HttpClient) http.get(worker)).close();
      producer.close();
    }
  }
}
