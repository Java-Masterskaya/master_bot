package ru.yandex.masterbot.application.intake;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface IntakeIdempotencyStore {
  record Record(String key, String requestHash, UUID applicationId) {}

  Optional<Record> findByKey(String key);

  void save(String key, String requestHash, UUID applicationId);

  int deleteOlderThan(Instant threshold);

  class DuplicateKeyException extends RuntimeException {
    public DuplicateKeyException(String key) {
      super("Idempotency key already exists: " + key);
    }
  }
}
