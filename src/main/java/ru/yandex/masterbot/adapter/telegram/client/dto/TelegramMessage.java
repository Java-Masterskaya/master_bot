package ru.yandex.masterbot.adapter.telegram.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/** Сообщение, включая минимальные данные недоступного сообщения callback. */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record TelegramMessage(
    long messageId,
    long date,
    TelegramUser from,
    TelegramChat chat,
    String text,
    JsonNode document,
    JsonNode sticker,
    JsonNode photo) {}
