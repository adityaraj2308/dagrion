package io.dagrion.sdk;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.*;
import org.junit.jupiter.api.Test;

class ClientTest {
  @Test
  void submissionCarriesStableKeyAndApiCredential() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    UUID run = UUID.randomUUID();
    List<String> seen = new ArrayList<>();
    server.createContext(
        "/api/projects",
        exchange -> {
          seen.add(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
          seen.add(exchange.getRequestHeaders().getFirst("X-API-Key"));
          byte[] bytes = ("{\"id\":\"" + run + "\"}").getBytes();
          exchange.sendResponseHeaders(200, bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
    try {
      var client =
          new DagrionClient("http://127.0.0.1:" + server.getAddress().getPort(), "test-key");
      assertEquals(run, client.submit(UUID.randomUUID(), UUID.randomUUID(), Map.of(), "same-key"));
      assertEquals(List.of("same-key", "test-key"), seen);
    } finally {
      server.stop(0);
    }
  }

  @Test
  void arbitraryHandlerTypesAreAcceptedAndDuplicatesRejected() {
    var worker = new Worker("test", "http://localhost", "secret", "localhost:9092", "group", 1);
    worker.handler("Anything_Custom", ctx -> Map.of());
    assertThrows(
        IllegalArgumentException.class, () -> worker.handler("Anything_Custom", ctx -> Map.of()));
    assertThrows(IllegalArgumentException.class, () -> worker.handler("bad.type", ctx -> Map.of()));
  }

  @Test
  void leaseLossIsVisibleToHandler() {
    var context =
        new TaskContext(
            new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode(), () -> true);
    assertThrows(IllegalStateException.class, context::checkLease);
  }
}
