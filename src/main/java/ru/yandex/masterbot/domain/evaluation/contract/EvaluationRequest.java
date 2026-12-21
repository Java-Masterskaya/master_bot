package ru.yandex.masterbot.domain.evaluation.contract;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Запрос на оценку заявки.
 *
 * <p>Передаётся оценщику для выполнения анализа текста заявки.
 *
 * @param schemaVersion Версия контракта запроса в формате 1.x.
 * @param jobId Уникальный идентификатор задания оценки.
 * @param applicationId Идентификатор заявки, которую необходимо оценить.
 * @param text Текст заявки для анализа: от 1 до 100 000 символов.
 */
public record EvaluationRequest(
    @NotBlank @Pattern(regexp = "^1\\.\\d+$") String schemaVersion,
    @NotNull UUID jobId,
    @NotNull UUID applicationId,
    @NotBlank @Size(max = 100_000) String text) {}
