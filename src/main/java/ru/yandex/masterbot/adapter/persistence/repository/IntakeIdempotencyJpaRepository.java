package ru.yandex.masterbot.adapter.persistence.repository;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.yandex.masterbot.adapter.persistence.entity.IdempotencyEntity;

public interface IntakeIdempotencyJpaRepository extends JpaRepository<IdempotencyEntity, String> {
  @Modifying
  @Query("DELETE FROM IdempotencyEntity e WHERE e.createdAt < :threshold")
  int deleteByCreatedAtBefore(@Param("threshold") Instant threshold);
}
