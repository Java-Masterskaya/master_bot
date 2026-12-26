package ru.yandex.masterbot.adapter.persistence.outbox;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import ru.yandex.masterbot.application.outbox.OutboxEvent;
import ru.yandex.masterbot.application.outbox.OutboxStore;

@Repository
public class JdbcOutboxStore implements OutboxStore {

  private final JdbcClient jdbc;

  public JdbcOutboxStore(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean insert(
      String type,
      String channel,
      String recipient,
      String text,
      String buttonsJson,
      String idempotencyKey) {
    return jdbc.sql(
                """
                INSERT INTO outbox (
                    event_type, channel, recipient, text, buttons,
                    idempotency_key
                )
                VALUES (
                    :type, :channel, :recipient, :text,
                    CAST(:buttons AS jsonb), :key
                )
                ON CONFLICT (idempotency_key) DO NOTHING
                """)
            .param("type", type)
            .param("channel", channel)
            .param("recipient", recipient)
            .param("text", text)
            .param("buttons", buttonsJson)
            .param("key", idempotencyKey)
            .update()
        == 1;
  }

  @Override
  public boolean insertPayload(String type, String payloadJson, String idempotencyKey) {
    return jdbc.sql(
                """
                INSERT INTO outbox (
                    event_type, payload, idempotency_key
                )
                VALUES (
                    :type, CAST(:payload AS jsonb), :key
                )
                ON CONFLICT (idempotency_key) DO NOTHING
                """)
            .param("type", type)
            .param("payload", payloadJson)
            .param("key", idempotencyKey)
            .update()
        == 1;
  }

  @Override
  public List<OutboxEvent> lockReady(Set<String> types, int limit) {
    return jdbc.sql(
            """
            SELECT
                id, event_type, channel, recipient, text, buttons,
                idempotency_key, attempts, payload, created_at, last_error
            FROM outbox
            WHERE status = 'PENDING'
              AND next_attempt_at <= statement_timestamp()
              AND event_type IN (:types)
            ORDER BY next_attempt_at, created_at, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """)
        .param("types", types)
        .param("limit", limit)
        .query((rs, row) ->
            new OutboxEvent(
                rs.getObject("id", UUID.class),
                rs.getString("event_type"),
                rs.getString("channel"),
                rs.getString("recipient"),
                rs.getString("text"),
                rs.getString("buttons"),
                rs.getString("idempotency_key"),
                rs.getInt("attempts"),
                rs.getString("payload"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getString("last_error")))
        .list();
  }

  @Override
  public void update(UUID id, String status, int attempts, long retryDelayMillis, String error) {
    jdbc.sql(
            """
            UPDATE outbox SET status = :status, attempts = :attempts,
              next_attempt_at = clock_timestamp() + :delay * interval '1 millisecond',
              last_error = :error, updated_at = clock_timestamp()
            WHERE id = :id
            """)
        .param("status", status)
        .param("attempts", attempts)
        .param("delay", retryDelayMillis)
        .param("error", error)
        .param("id", id)
        .update();
  }
}
