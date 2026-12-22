package ru.yandex.masterbot.application.outbox;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Хранилище исходящих событий. */
public interface OutboxStore {

  boolean insert(
      String type,
      String channel,
      String recipient,
      String text,
      String buttonsJson,
      String idempotencyKey);

  boolean insertPayload(String type, String payloadJson, String idempotencyKey);

  List<OutboxEvent> lockReady(Set<String> types, int limit);

  void update(UUID id, String status, int attempts, long retryDelayMillis, String error);
}
