package ru.yandex.masterbot.adapter.yandex360.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * DTO отдельного обновления, полученного от API Яндекс Мессенджера.
 *
 * @param updateId уникальный идентификатор обновления
 * @param messageId идентификатор сообщения
 * @param timestamp время создания сообщения
 * @param chat информация о чате
 * @param from информация об отправителе
 * @param text текст сообщения
 * @param botRequest информация о запросе пользователя к боту, включая нажатие кнопки
 */
public record YandexUpdate(
    @JsonProperty("update_id") Long updateId,
    @JsonProperty("message_id") Long messageId,
    Long timestamp,
    YandexChat chat,
    YandexUser from,
    String text,
    @JsonProperty("bot_request") YandexBotRequest botRequest) {}
