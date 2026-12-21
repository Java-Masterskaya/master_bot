package ru.yandex.masterbot.domain.evaluation.contract;

import jakarta.validation.constraints.PositiveOrZero;

/**
 * Статистика использования токенов моделью.
 *
 * @param promptTokens Количество токенов, использованных во входном запросе.
 * @param completionTokens Количество токенов, использованных при генерации ответа.
 */
public record Usage(@PositiveOrZero int promptTokens, @PositiveOrZero int completionTokens) {}
