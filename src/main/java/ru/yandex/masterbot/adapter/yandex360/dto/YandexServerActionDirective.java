package ru.yandex.masterbot.adapter.yandex360.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Директива вызова серверного действия при нажатии кнопки. */
public record YandexServerActionDirective(
    String type, String name, @JsonProperty("payload") String payload) {}
