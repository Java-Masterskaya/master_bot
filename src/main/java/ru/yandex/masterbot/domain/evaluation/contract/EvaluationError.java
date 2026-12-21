package ru.yandex.masterbot.domain.evaluation.contract;

import jakarta.validation.constraints.NotBlank;

/**
 * Описание ошибки, возникшей при выполнении оценки.
 *
 * <p>Используется для передачи диагностической информации от оценщика приложению.
 *
 * @param code Машиночитаемый код ошибки.
 * @param message Человекочитаемое описание ошибки.
 */
public record EvaluationError(@NotBlank String code, @NotBlank String message) {}
