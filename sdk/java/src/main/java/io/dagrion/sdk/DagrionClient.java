package io.dagrion.sdk;

import com.fasterxml.jackson.databind.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/** Thread-safe API client. Caller supplies stable idempotency keys across network retries. */
public final class DagrionClient {
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
  private final ObjectMapper json = new ObjectMapper();
  private final String base;
  private final String header;
  private final String credential;

  public DagrionClient(String base, String apiKey) {
    this(base, "X-API-Key", apiKey);
  }

  private DagrionClient(String base, String header, String credential) {
    this.base = base.replaceAll("/+$", "");
    this.header = header;
    this.credential = credential;
  }

  public static DagrionClient bearer(String base, String jwt) {
    return new DagrionClient(base, "Authorization", "Bearer " + jwt);
  }

  public static DagrionClient login(String base, String email, String password) throws Exception {
    var anonymous = new DagrionClient(base, "X-API-Key", "");
    String token =
        anonymous
            .request("POST", "/auth/login", Map.of("email", email, "password", password), Map.of())
            .path("token")
            .asText();
    return bearer(base, token);
  }

  public UUID submit(UUID project, UUID version, Map<String, Object> input, String idempotencyKey)
      throws Exception {
    return UUID.fromString(
        request(
                "POST",
                "/projects/" + project + "/runs",
                Map.of("versionId", version, "input", input),
                Map.of("Idempotency-Key", idempotencyKey))
            .path("id")
            .asText());
  }

  public JsonNode status(UUID run) throws Exception {
    return request("GET", "/runs/" + run, null, Map.of());
  }

  public void cancel(UUID run) throws Exception {
    request("POST", "/runs/" + run + "/cancel", Map.of(), Map.of());
  }

  public JsonNode define(UUID project, String name) throws Exception {
    return request("POST", "/projects/" + project + "/definitions", Map.of("name", name), Map.of());
  }

  public JsonNode publish(UUID definition, List<Map<String, Object>> tasks) throws Exception {
    return request(
        "POST", "/definitions/" + definition + "/versions", Map.of("tasks", tasks), Map.of());
  }

  public JsonNode request(String method, String path, Object body, Map<String, String> headers)
      throws Exception {
    var builder =
        HttpRequest.newBuilder(URI.create(base + "/api" + path))
            .timeout(Duration.ofSeconds(15))
            .header("Content-Type", "application/json");
    if (!credential.isBlank()) builder.header(header, credential);
    headers.forEach(builder::header);
    builder.method(
        method,
        body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
    var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() / 100 != 2)
      throw new ApiException(response.statusCode(), response.body());
    return response.body().isBlank() ? json.createObjectNode() : json.readTree(response.body());
  }

  public static final class ApiException extends Exception {
    public final int status;

    public ApiException(int status, String message) {
      super("HTTP " + status + ": " + message);
      this.status = status;
    }
  }
}
