package ru.yandex.masterbot.adapter.persistence.adapter;

import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.adapter.persistence.repository.OutboxJpaRepository;
import ru.yandex.masterbot.application.intake.OutboxStore;

@Repository
public class OutboxStoreAdapter implements OutboxStore {

  private final OutboxJpaRepository repository;

  public OutboxStoreAdapter(OutboxJpaRepository repository) {
    this.repository = repository;
  }

  /**
   * Сохраняет исходящее сообщение в рамках транзакции обработки входящего события.
   *
   * <p>Повторная вставка с тем же idempotencyKey не создаёт дубликат.
   */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void save(
      String eventType, String channel, String recipient, String text, String idempotencyKey) {
    Objects.requireNonNull(eventType, "eventType must not be null");
    Objects.requireNonNull(channel, "channel must not be null");
    Objects.requireNonNull(recipient, "recipient must not be null");
    Objects.requireNonNull(text, "text must not be null");
    Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");

    if (idempotencyKey.isBlank()) {
      throw new IllegalArgumentException("idempotencyKey must not be blank");
    }

    repository.insertIfAbsent(
        UUID.randomUUID(), eventType, channel, recipient, text, idempotencyKey);
  }
}
