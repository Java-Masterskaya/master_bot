package ru.yandex.masterbot.adapter.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import ru.yandex.masterbot.adapter.persistence.entity.embeddable.ChannelInboxId;
import ru.yandex.masterbot.port.EventStatus;

/** Входящее событие от внешних каналов. */
@Entity
@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PRIVATE, force = true)
@Table(name = "channel_inbox")
public class ChannelInboxEntity {

  /** Составной первичный ключ (channel, update_id). */
  @EmbeddedId private ChannelInboxId id;

  /** Полное тело входящего события. */
  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
  private String payload;

  /** Время получения события приложением. */
  @CreationTimestamp
  @Column(name = "received_at", nullable = false, updatable = false)
  private Instant receivedAt;

  /** Состояние обработки входящего события. */
  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false)
  private EventStatus status;

  /** Последняя ошибка обработки. */
  @Column(name = "last_error")
  private String lastError;

  /** Время успешного завершения обработки. */
  @Column(name = "processed_at")
  private Instant processedAt;
}
