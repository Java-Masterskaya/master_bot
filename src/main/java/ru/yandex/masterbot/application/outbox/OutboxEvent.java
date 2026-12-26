package ru.yandex.masterbot.application.outbox;

import java.time.Instant;
import java.util.UUID;

/** Запись очереди, полученная релеем для доставки. */
public record OutboxEvent(
    UUID id,
    String type,
    String channel,
    String recipient,
    String text,
    String buttonsJson,
    String idempotencyKey,
    int attempts,
    String payloadJson,
    Instant createdAt,
    String lastError) {}
