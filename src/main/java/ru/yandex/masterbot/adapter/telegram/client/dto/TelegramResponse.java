package ru.yandex.masterbot.adapter.telegram.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/** Оболочка ответа Bot API. */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record TelegramResponse<T>(
    Boolean ok,
    T result,
    Integer errorCode,
    String description,
    TelegramResponseParameters parameters) {}
