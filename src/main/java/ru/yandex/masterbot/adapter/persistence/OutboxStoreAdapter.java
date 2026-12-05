package ru.yandex.masterbot.adapter.persistence;

import java.time.Instant;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.adapter.persistence.entity.OutboxEntity;
import ru.yandex.masterbot.adapter.persistence.repository.OutboxJpaRepository;
import ru.yandex.masterbot.application.intake.OutboxStore;

@Repository
public class OutboxStoreAdapter implements OutboxStore {
  private final OutboxJpaRepository repository;

  public OutboxStoreAdapter(OutboxJpaRepository repository) {
    this.repository = repository;
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void save(
      String eventType, String channel, String recipient, String text, String idempotencyKey) {
    if (repository.existsByIdempotencyKey(idempotencyKey)) {
      return;
    }
    try {
      repository.saveAndFlush(
          new OutboxEntity(
              UUID.randomUUID(),
              eventType,
              channel,
              recipient,
              text,
              idempotencyKey,
              Instant.now()));
    } catch (DataIntegrityViolationException e) {
      // UNIQUE conflict — событие уже записано параллельно, это ок.
    }
  }
}
