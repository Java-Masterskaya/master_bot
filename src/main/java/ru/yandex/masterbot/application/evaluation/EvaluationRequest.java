package ru.yandex.masterbot.application.evaluation;

import java.util.UUID;

/**
 * Запрос на оценку заявки.
 *
 * @param schemaVersion версия схемы запроса
 * @param jobId идентификатор задания
 * @param applicationId идентификатор заявки
 * @param text текст заявки для оценки
 */
public record EvaluationRequest(
    String schemaVersion, UUID jobId, UUID applicationId, String text) {}
