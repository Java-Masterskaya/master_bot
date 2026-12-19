package ru.yandex.masterbot.port;

import ru.yandex.masterbot.domain.channel.OutgoingMessage;

/** Записывает уведомление с уникальным ключом в текущей бизнес-транзакции. */
public interface NotificationOutbox {
  void enqueue(String eventType, OutgoingMessage message);
}
