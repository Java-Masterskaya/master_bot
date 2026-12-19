package ru.yandex.masterbot.domain.evaluation.contract;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Arrays;


/**
 * Возможные рекомендации по результатам оценки заявки.
 * <p>
 * Значения соответствуют Python-контракту Recommendation.
 */
public enum Recommendation {

    /** Рекомендуется принять заявку. */
    ACCEPT("accept"),

    /** Рекомендуется отклонить заявку. */
    REJECT("reject"),

    /** Необходимо запросить дополнительные сведения. */
    CLARIFY("clarify"),

    /** Рекомендуется упростить предложенную задачу. */
    SIMPLIFY("simplify"),

    /** Требуется рассмотрение экспертом. */
    EXPERTISE("expertise");

    private final String value;

    Recommendation(String value) {
        this.value = value;
    }

    /** Возвращает значение для сериализации в JSON. */
    @JsonValue
    public String value() {
        return value;
    }

    /** Преобразует строковое значение JSON в рекомендацию. */
    @JsonCreator
    public static Recommendation fromValue(String value) {
        return Arrays.stream(values())
                .filter(item -> item.value.equals(value))
                .findFirst()
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Unknown recommendation: " + value
                        )
                );
    }
}
