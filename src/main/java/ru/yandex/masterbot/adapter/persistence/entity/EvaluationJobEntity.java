package ru.yandex.masterbot.adapter.persistence.entity;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;
import ru.yandex.masterbot.domain.evaluation.EvaluationJobStatus;

/**
 * JPA-сущность задания на оценку заявки.
 *
 * <p>Хранит состояние выполнения оценки, информацию о повторных попытках и данные блокировки
 * задания worker-процессом.
 */
@Entity
@Getter
@Setter
@Builder
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PROTECTED, force = true)
@Table(name = "evaluation_jobs")
public class EvaluationJobEntity {

  /** Идентификатор задания оценки. */
  @Id private UUID id;

  /** Идентификатор заявки, для которой выполняется оценка. */
  @Column(name = "application_id", nullable = false)
  private UUID applicationId;

  /** Текущий статус задания. */
  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false)
  private EvaluationJobStatus status;

  /** Количество выполненных попыток. */
  @Column(name = "attempts", nullable = false)
  private int attempts;

  /** Время следующей попытки выполнения. */
  @Column(name = "next_attempt_at")
  private Instant nextAttemptAt;

  /** Время начала выполнения задания worker-процессом. */
  @Column(name = "locked_at")
  private Instant lockedAt;

  /** Идентификатор worker-процесса, захватившего задание. */
  @Column(name = "locked_by")
  private String lockedBy;

  /** Последняя ошибка выполнения задания. */
  @Column(name = "last_error")
  private String lastError;

  /** Исходный JSON-запрос на оценку заявки. */
  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "request_payload", nullable = false, columnDefinition = "jsonb")
  private JsonNode requestPayload;

  /** Дата создания задания. */
  @CreationTimestamp
  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  /** Дата последнего изменения задания. */
  @UpdateTimestamp
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  /** Дата завершения задания. */
  @Column(name = "completed_at")
  private Instant completedAt;
}
