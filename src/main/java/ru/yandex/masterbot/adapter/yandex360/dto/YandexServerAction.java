package ru.yandex.masterbot.adapter.yandex360.dto;

import com.fasterxml.jackson.databind.JsonNode;

/** DTO действия, полученного при нажатии кнопки бота. */
public record YandexServerAction(String name, JsonNode payload) {}
