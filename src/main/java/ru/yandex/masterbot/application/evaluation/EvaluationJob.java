package ru.yandex.masterbot.application.evaluation;

import java.time.Instant;
import java.util.UUID;
import lombok.Builder;
import ru.yandex.masterbot.domain.evaluation.EvaluationJobStatus;

/**
 * Модель задания на оценку заявки.
 *
 * @param id идентификатор задания оценки
 * @param applicationId идентификатор заявки
 * @param status текущий статус задания
 * @param attempts количество выполненных попыток
 * @param nextAttemptAt время следующей попытки выполнения
 * @param lockedAt время начала выполнения задания worker-процессом
 * @param lockedBy идентификатор worker-процесса, захватившего задание
 * @param lastError последняя ошибка выполнения задания
 * @param requestPayload запрос, передаваемый оценщику
 * @param createdAt дата создания задания
 * @param updatedAt дата последнего изменения задания
 * @param completedAt дата завершения задания
 */
@Builder
public record EvaluationJob(
    UUID id,
    UUID applicationId,
    EvaluationJobStatus status,
    int attempts,
    Instant nextAttemptAt,
    Instant lockedAt,
    String lockedBy,
    String lastError,
    EvaluationRequest requestPayload,
    Instant createdAt,
    Instant updatedAt,
    Instant completedAt) {}
