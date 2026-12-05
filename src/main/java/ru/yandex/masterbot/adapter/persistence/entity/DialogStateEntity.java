package ru.yandex.masterbot.adapter.persistence.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.Map;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;
import ru.yandex.masterbot.adapter.persistence.entity.embeddable.DialogStateId;

/**
 * JPA-сущность для хранения текущего состояния диалога пользователя.
 *
 * <p>Одна запись соответствует одному активному диалогу пользователя в конкретном канале.
 *
 * <p>Составной первичный ключ состоит из канала и идентификатора пользователя.
 *
 * <p>Поле data хранит дополнительные данные сценария в формате JSONB: промежуточные ответы
 * пользователя и другие данные диалога.
 *
 * <p>Состояние сохраняется между перезапусками приложения и обновляется при изменении шага диалога
 * или получении нового ответа.
 */
@Entity
@Getter
@Setter
@Builder
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PRIVATE, force = true)
@Table(name = "dialog_states")
public class DialogStateEntity {

  /** Составной первичный ключ: канал + идентификатор пользователя. */
  @EmbeddedId private DialogStateId id;

  /**
   * Текущий шаг или состояние диалогового сценария.
   *
   * <p>Например: WAITING_FOR_GOAL, WAITING_FOR_BUDGET, CONFIRMING_APPLICATION.
   */
  @Column(name = "state", nullable = false, length = 100)
  private String state;

  /**
   * Дополнительные данные диалога в формате JSONB.
   *
   * <p>Хранит промежуточные ответы пользователя и другие данные, необходимые для продолжения
   * сценария.
   */
  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "data", nullable = false, columnDefinition = "jsonb")
  private Map<String, Object> data;

  /**
   * Время последнего изменения состояния диалога.
   *
   * <p>Обновляется Hibernate при создании и изменении записи.
   */
  @UpdateTimestamp
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;
}
