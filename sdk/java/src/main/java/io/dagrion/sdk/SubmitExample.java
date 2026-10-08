package io.dagrion.sdk;

import java.util.*;

public class SubmitExample {
  public static void main(String[] args) throws Exception {
    var client =
        new DagrionClient(
            System.getenv().getOrDefault("DAGRION_URL", "http://localhost:8080"),
            System.getenv("DAGRION_API_KEY"));
    UUID run =
        client.submit(
            UUID.fromString(args[0]),
            UUID.fromString(args[1]),
            Map.of("orderId", args[2]),
            args[3]);
    System.out.println(client.status(run).toPrettyString());
  }
}
