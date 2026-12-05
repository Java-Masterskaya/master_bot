package ru.yandex.masterbot.application.intake;

public interface OutboxStore {
  void save(String eventType, String channel, String recipient, String text, String idempotencyKey);
}
