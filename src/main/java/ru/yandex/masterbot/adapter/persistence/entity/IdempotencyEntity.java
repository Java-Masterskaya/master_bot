package ru.yandex.masterbot.adapter.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "intake_idempotency")
public class IdempotencyEntity {

  @Id
  @Column(name = "key", nullable = false, length = 255)
  private String key;

  @Column(name = "request_hash", nullable = false, length = 128)
  private String requestHash;

  @Column(name = "application_id", nullable = false)
  private UUID applicationId;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  protected IdempotencyEntity() {}

  public IdempotencyEntity(String key, String requestHash, UUID applicationId, Instant createdAt) {
    this.key = key;
    this.requestHash = requestHash;
    this.applicationId = applicationId;
    this.createdAt = createdAt;
  }

  public String getKey() {
    return key;
  }

  public String getRequestHash() {
    return requestHash;
  }

  public UUID getApplicationId() {
    return applicationId;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }
}
