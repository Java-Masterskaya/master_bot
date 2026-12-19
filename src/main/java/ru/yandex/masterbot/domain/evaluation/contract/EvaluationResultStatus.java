package ru.yandex.masterbot.domain.evaluation.contract;

/**
 * Статусы результата, возвращаемого оценщиком.
 */
public enum EvaluationResultStatus {

    /** Оценка успешно завершена. */
    DONE,

    /** Оценка завершилась ошибкой. */
    FAILED
}
