package ru.yandex.masterbot.domain.evaluation.contract;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.List;
import java.util.UUID;

/**
 * Полный результат оценки заявки, возвращаемый оценщиком.
 *
 * <p>Структура соответствует контракту {@code eval.results.v1.json} и {@code
 * evaluation_contract.py}. Хранится целиком в JSONB, что позволяет расширять контракт без изменения
 * структуры таблицы {@code evaluation_results}.
 *
 * @param schemaVersion Версия схемы результата. Для текущего контракта — 1.0.
 * @param jobId Идентификатор задания, для которого сформирован результат.
 * @param status Итоговый статус выполнения оценки.
 * @param recommendation Итоговая рекомендация оценщика. Может отсутствовать, например, если оценка
 *     завершилась ошибкой.
 * @param finalReasons Список причин, обосновывающих итоговую рекомендацию.
 * @param tasksAssessment Результаты оценки отдельных задач заявки.
 * @param questions Вопросы, которые необходимо уточнить у автора заявки.
 * @param responseDraft Черновик ответа или обратной связи для автора заявки.
 * @param degraded Признак выполнения оценки в ограниченном или упрощённом режиме. true означает,
 *     что результат получен с определёнными ограничениями.
 * @param errors Список ошибок и предупреждений, возникших при оценке.
 * @param usage Статистика использования токенов.
 * @param model Название использованной модели.
 * @param evaluatorVersion Версия оценщика, сформировавшего результат.
 * @param durationMs Продолжительность выполнения оценки в миллисекундах.
 */
public record EvaluationResultPayload(
    @NotNull String schemaVersion,
    @NotNull UUID jobId,
    @NotNull EvaluationResultStatus status,
    Recommendation recommendation,
    @NotNull List<@NotBlank String> finalReasons,
    @NotNull List<@Valid TaskAssessment> tasksAssessment,
    @NotNull List<@NotBlank String> questions,
    String responseDraft,
    boolean degraded,
    @NotNull List<@Valid EvaluationError> errors,
    @NotNull @Valid Usage usage,
    @NotBlank String model,
    @NotBlank String evaluatorVersion,
    @PositiveOrZero long durationMs) {}
