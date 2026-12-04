package ru.yandex.masterbot.adapter.persistence.entity.embeddable;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import lombok.*;

/**
 * Составной идентификатор состояния диалога.
 *
 * <p>Объединяет канал коммуникации и идентификатор пользователя. Один и тот же userId в разных
 * каналах представляет разные записи.
 */
@Getter
@Setter
@Embeddable
@EqualsAndHashCode
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PRIVATE, force = true)
public class DialogStateId implements Serializable {

  /** Канал коммуникации. */
  @Column(name = "channel", nullable = false, length = 50)
  private String channel;

  /** Идентификатор пользователя в рамках канала. */
  @Column(name = "user_id", nullable = false)
  private String userId;
}
