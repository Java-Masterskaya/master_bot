package ru.yandex.masterbot.adapter.persistence.entity.embeddable;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import lombok.*;

/** Составной первичный ключ для {@code channel_inbox}. */
@Getter
@Setter
@Embeddable
@EqualsAndHashCode
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChannelInboxId implements Serializable {

  /** Канал, от которого получено обновление. */
  @Column(name = "channel", nullable = false, length = 50)
  private String channel;

  /** Уникальный идентификатор обновления во внешней системе. */
  @Column(name = "update_id", nullable = false, length = 255)
  private String updateId;
}
