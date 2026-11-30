package ru.yandex.masterbot.adapter.persistence;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.adapter.persistence.entity.IdempotencyEntity;
import ru.yandex.masterbot.adapter.persistence.repository.IntakeIdempotencyJpaRepository;
import ru.yandex.masterbot.application.intake.IntakeIdempotencyStore;

@Repository
public class IntakeIdempotencyStoreAdapter implements IntakeIdempotencyStore {
  private final IntakeIdempotencyJpaRepository repository;

  public IntakeIdempotencyStoreAdapter(IntakeIdempotencyJpaRepository repository) {
    this.repository = repository;
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<Record> findByKey(String key) {
    return repository
        .findById(key)
        .map(e -> new Record(e.getKey(), e.getRequestHash(), e.getApplicationId()));
  }

  @Override
  @Transactional
  public int deleteOlderThan(Instant threshold) {
    return repository.deleteByCreatedAtBefore(threshold);
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void save(String key, String requestHash, UUID applicationId) {
    try {
      repository.saveAndFlush(
          new IdempotencyEntity(key, requestHash, applicationId, Instant.now()));
    } catch (DataIntegrityViolationException e) {
      throw new DuplicateKeyException(key);
    }
  }
}
