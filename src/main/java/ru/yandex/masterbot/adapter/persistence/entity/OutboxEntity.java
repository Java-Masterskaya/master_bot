package ru.yandex.masterbot.adapter.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbox")
public class OutboxEntity {

  @Id private UUID id;

  @Column(name = "event_type", nullable = false, length = 100)
  private String eventType;

  @Column(name = "channel", nullable = false, length = 50)
  private String channel;

  @Column(name = "recipient", nullable = false, length = 255)
  private String recipient;

  @Column(name = "text", nullable = false, columnDefinition = "text")
  private String text;

  @Column(name = "idempotency_key", nullable = false, unique = true)
  private String idempotencyKey;

  @Column(name = "status", nullable = false)
  private String status = "PENDING";

  @Column(name = "attempts", nullable = false)
  private int attempts = 0;

  @Column(name = "next_attempt_at", nullable = false)
  private Instant nextAttemptAt;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  protected OutboxEntity() {}

  public OutboxEntity(
      UUID id,
      String eventType,
      String channel,
      String recipient,
      String text,
      String idempotencyKey,
      Instant now) {
    this.id = id;
    this.eventType = eventType;
    this.channel = channel;
    this.recipient = recipient;
    this.text = text;
    this.idempotencyKey = idempotencyKey;
    this.nextAttemptAt = now;
    this.createdAt = now;
    this.updatedAt = now;
  }
}
