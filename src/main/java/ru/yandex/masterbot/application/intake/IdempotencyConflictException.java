package ru.yandex.masterbot.application.intake;

public class IdempotencyConflictException extends RuntimeException {
  private final String key;

  public IdempotencyConflictException(String key) {
    super("Idempotency key already used with a different request body: " + key);
    this.key = key;
  }

  public String getKey() {
    return key;
  }
}
