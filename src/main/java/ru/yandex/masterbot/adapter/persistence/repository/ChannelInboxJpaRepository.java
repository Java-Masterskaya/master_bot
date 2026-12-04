package ru.yandex.masterbot.adapter.persistence.repository;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.jspecify.annotations.NonNull;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.yandex.masterbot.adapter.persistence.entity.ChannelInboxEntity;
import ru.yandex.masterbot.adapter.persistence.entity.embeddable.ChannelInboxId;

public interface ChannelInboxJpaRepository
    extends JpaRepository<ChannelInboxEntity, ChannelInboxId> {

  /** Получить событие по каналу и идентификатору обновления. */
  @NonNull Optional<ChannelInboxEntity> findById(@NonNull ChannelInboxId id);

  /**
   * Получить событие с блокировкой строки. Защищает от одновременной обработки одного события
   * несколькими потоками.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      """
      SELECT e
      FROM ChannelInboxEntity e
      WHERE e.id = :id
      """)
  Optional<ChannelInboxEntity> findByIdForUpdate(@Param("id") ChannelInboxId id);

  @Modifying
  @Query(
      value =
          """
          INSERT INTO channel_inbox (channel, update_id, payload, status)
          VALUES (:channel, :updateId, CAST(:payload AS jsonb), 'RECEIVED')
          ON CONFLICT (channel, update_id) DO NOTHING
          """,
      nativeQuery = true)
  int insertIfAbsent(
      @Param("channel") String channel,
      @Param("updateId") String updateId,
      @Param("payload") String payload);
}
