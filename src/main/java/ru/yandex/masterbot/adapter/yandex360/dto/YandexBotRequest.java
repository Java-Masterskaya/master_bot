package ru.yandex.masterbot.adapter.yandex360.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

/** DTO запроса, отправленного пользователем боту. */
public record YandexBotRequest(
    @JsonProperty("server_action") YandexServerAction serverAction,
    @JsonProperty("element_id") String elementId,
    JsonNode errors) {}
