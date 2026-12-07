package ru.yandex.masterbot.adapter.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.yandex.masterbot.adapter.persistence.entity.ChannelInboxEntity;
import ru.yandex.masterbot.adapter.persistence.entity.ChannelInboxEntityId;

public interface ChannelInboxJpaRepository
    extends JpaRepository<ChannelInboxEntity, ChannelInboxEntityId> {
  @Modifying
  @Query(
      value =
          """
          INSERT INTO channel_inbox (channel, update_id, payload, received_at, status)
          VALUES (:channel, :updateId, CAST(:payload AS jsonb), NOW(), 'RECEIVED')
          ON CONFLICT (channel, update_id) DO NOTHING
          """,
      nativeQuery = true)
  int insertIfAbsent(
      @Param("channel") String channel,
      @Param("updateId") String updateId,
      @Param("payload") String payloadJson);
}
