package ru.yandex.masterbot.adapter.persistence.repository;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.yandex.masterbot.adapter.persistence.entity.OutboxEntity;

public interface OutboxJpaRepository extends JpaRepository<OutboxEntity, UUID> {

  boolean existsByIdempotencyKey(String idempotencyKey);

  /** Атомарно добавляет запись. Если idempotency_key уже существует, ничего не делает. */
  @Modifying
  @Query(
      value =
          """
          INSERT INTO outbox (id, event_type, channel, recipient, text, idempotency_key)
          VALUES (:id, :eventType, :channel, :recipient, :text, :idempotencyKey)
          ON CONFLICT (idempotency_key) DO NOTHING
          """,
      nativeQuery = true)
  int insertIfAbsent(
      @Param("id") UUID id,
      @Param("eventType") String eventType,
      @Param("channel") String channel,
      @Param("recipient") String recipient,
      @Param("text") String text,
      @Param("idempotencyKey") String idempotencyKey);
}
