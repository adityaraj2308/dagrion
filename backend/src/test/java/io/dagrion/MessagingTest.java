package io.dagrion;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.support.TransactionTemplate;

class MessagingTest {
  @Test
  @SuppressWarnings("unchecked")
  void enqueuesBatchBeforeWaitingAndMarksOnlyAfterAllAcknowledgements() {
    JdbcTemplate db = mock(JdbcTemplate.class);
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    TransactionTemplate tx = mock(TransactionTemplate.class);
    doAnswer(call -> {
      ((Consumer<org.springframework.transaction.TransactionStatus>) call.getArgument(0)).accept(null);
      return null;
    }).when(tx).executeWithoutResult(any());
    when(db.queryForList(anyString())).thenReturn(List.of(
        Map.of("id", 1L, "topic", "tasks", "message_key", "one", "payload", "{}"),
        Map.of("id", 2L, "topic", "tasks", "message_key", "two", "payload", "{}")));
    CompletableFuture<SendResult<String, String>> first = new CompletableFuture<>();
    when(kafka.send("tasks", "one", "{}")).thenReturn(first);
    when(kafka.send("tasks", "two", "{}")).thenAnswer(call -> {
      verify(db, never()).batchUpdate(anyString(), anyList());
      first.complete(null);
      return CompletableFuture.completedFuture(null);
    });
    new Messaging(db, kafka, tx, null, null).publish();
    verify(db).batchUpdate(contains("clock_timestamp()"), argThat((List<Object[]> ids) -> ids.size() == 2));
  }

  @Test
  @SuppressWarnings("unchecked")
  void failedAcknowledgementRollsBackWithoutMarkingSent() {
    JdbcTemplate db = mock(JdbcTemplate.class);
    KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    TransactionTemplate tx = mock(TransactionTemplate.class);
    doAnswer(call -> {
      assertThrows(IllegalStateException.class,
          () -> ((Consumer<org.springframework.transaction.TransactionStatus>) call.getArgument(0)).accept(null));
      return null;
    }).when(tx).executeWithoutResult(any());
    when(db.queryForList(anyString())).thenReturn(List.of(
        Map.of("id", 1L, "topic", "tasks", "message_key", "one", "payload", "{}")));
    when(kafka.send(anyString(), anyString(), anyString()))
        .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));
    new Messaging(db, kafka, tx, null, null).publish();
    verify(db, never()).batchUpdate(anyString(), anyList());
  }
}
