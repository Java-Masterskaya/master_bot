package ru.yandex.masterbot.adapter.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UpdateTimestamp;

/** Позиция последнего полученного обновления для каждого канала. */
@Entity
@Table(name = "channel_cursor")
@Getter
@Setter
@Builder
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PRIVATE, force = true)
public class ChannelCursorEntity {

  /** Канал, для которого хранится курсор. */
  @Id
  @Column(name = "channel", nullable = false, length = 50)
  private String channel;

  /** Значение курсора. */
  @Column(name = "cursor_value", columnDefinition = "TEXT")
  private String cursorValue;

  /** Время последнего обновления курсора. */
  @UpdateTimestamp
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;
}
