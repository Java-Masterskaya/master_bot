package ru.yandex.masterbot.adapter.persistence.repository;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.yandex.masterbot.adapter.persistence.entity.OutboxEntity;

public interface OutboxJpaRepository extends JpaRepository<OutboxEntity, UUID> {
  boolean existsByIdempotencyKey(String idempotencyKey);
}
