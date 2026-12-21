package ru.yandex.masterbot.domain.evaluation.contract;

import java.time.Instant;
import java.util.UUID;

/**
 * Результат оценки, сохранённый в базе данных.
 *
 * <p>Соответствует таблице evaluation_results. Для одного задания допускается не более одной
 * записи.
 *
 * @param jobId Идентификатор задания и одновременно первичный ключ записи.
 * @param payload Полный результат оценки в формате JSON-контракта.
 * @param createdAt Дата и время сохранения результата.
 */
public record EvaluationResult(UUID jobId, EvaluationResultPayload payload, Instant createdAt) {}
