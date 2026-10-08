package io.dagrion;

import java.util.*;
import org.slf4j.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
@ConditionalOnProperty(name = "dagrion.messaging", havingValue = "true", matchIfMissing = true)
public class Messaging {
  private final JdbcTemplate db;
  private final KafkaTemplate<String, String> kafka;
  private final TransactionTemplate tx;
  private final ResultConsumer results;
  private final Json json;
  private static final Logger log = LoggerFactory.getLogger(Messaging.class);

  public Messaging(
      JdbcTemplate db,
      KafkaTemplate<String, String> kafka,
      TransactionTemplate tx,
      ResultConsumer results,
      Json json) {
    this.db = db;
    this.kafka = kafka;
    this.tx = tx;
    this.results = results;
    this.json = json;
  }

  @Bean
  DefaultErrorHandler kafkaErrorHandler() {
    return new DefaultErrorHandler(new FixedBackOff(2000, FixedBackOff.UNLIMITED_ATTEMPTS));
  }

  @Scheduled(fixedDelay = 300)
  public void publish() {
    try {
      tx.executeWithoutResult(
          status -> {
            for (var row :
                db.queryForList(
                    "select * from outbox where sent_at is null order by id limit 20 for update"
                        + " skip locked")) {
              try {
                kafka
                    .send(
                        (String) row.get("topic"),
                        (String) row.get("message_key"),
                        row.get("payload").toString())
                    .get(10, java.util.concurrent.TimeUnit.SECONDS);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted publishing", e);
              } catch (Exception e) {
                throw new IllegalStateException("Kafka publish failed", e);
              }
              db.update("update outbox set sent_at=now() where id=?", row.get("id"));
            }
          });
    } catch (RuntimeException e) {
      log.error("Outbox publish rolled back; will retry", e);
    }
  }

  @KafkaListener(topics = "dagrion.results", groupId = "dagrion-results-v1")
  public void result(org.apache.kafka.clients.consumer.ConsumerRecord<String, String> record) {
    results.accept(record);
  }
}
