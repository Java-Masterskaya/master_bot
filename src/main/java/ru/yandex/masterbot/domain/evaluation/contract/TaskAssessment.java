package ru.yandex.masterbot.domain.evaluation.contract;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Оценка отдельной задачи из заявки.
 *
 * <p>Содержит описание задачи, категорию рекомендации и пояснение оценщика.
 *
 * @param task Название или описание оцениваемой задачи.
 * @param category Категория оценки задачи.
 * @param reason Обоснование выбранной категории.
 */
public record TaskAssessment(
    @NotBlank String task, @NotNull Recommendation category, @NotBlank String reason) {}
