package ru.yandex.masterbot.domain.requester;

/** Информация об инициаторе заявки. */
public record Requester(String channel, String userId, String chatId, String name) {}
