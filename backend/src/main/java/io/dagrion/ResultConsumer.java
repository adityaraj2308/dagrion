package io.dagrion;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Malformed data is quarantined by topic/partition/offset; infrastructure exceptions must
 * propagate.
 */
@Component
public class ResultConsumer {
  private final Engine engine;
  private final Json json;
  private final JdbcTemplate db;

  public ResultConsumer(Engine engine, Json json, JdbcTemplate db) {
    this.engine = engine;
    this.json = json;
    this.db = db;
  }

  @Transactional
  public void accept(ConsumerRecord<String, String> record) {
    Model.Result result;
    try {
      JsonNode node = json.read(record.value(), JsonNode.class);
      if (!node.path("success").isBoolean())
        throw new IllegalArgumentException("success must be boolean");
      result = json.read(record.value(), Model.Result.class);
      if (result.attemptId() == null
          || result.sessionId() == null
          || result.workerId() == null
          || result.workerId().isBlank())
        throw new IllegalArgumentException("Missing ownership fields");
      if (result.output() != null
          && json.write(result.output()).getBytes(java.nio.charset.StandardCharsets.UTF_8).length
              > 65536) {
        throw new IllegalArgumentException("Output exceeds limit");
      }
    } catch (IllegalArgumentException invalid) {
      db.update(
          """
          INSERT INTO rejected_result(topic,partition_id,message_offset,payload_hash,reason)
          VALUES(?,?,?,?,?) ON CONFLICT DO NOTHING
          """,
          record.topic(),
          record.partition(),
          record.offset(),
          Json.hash(record.value() == null ? "null" : record.value()),
          "Invalid result envelope");
      return;
    }
    engine.result(result);
  }
}
