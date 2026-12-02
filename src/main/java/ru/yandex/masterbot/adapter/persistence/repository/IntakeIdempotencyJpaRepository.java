package ru.yandex.masterbot.adapter.persistence.repository;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.yandex.masterbot.adapter.persistence.entity.IdempotencyEntity;

public interface IntakeIdempotencyJpaRepository extends JpaRepository<IdempotencyEntity, String> {
  @Modifying
  @Query("DELETE FROM IdempotencyEntity e WHERE e.createdAt < :threshold")
  int deleteByCreatedAtBefore(@Param("threshold") Instant threshold);

  @Modifying
  @Query(
      value =
          """
          INSERT INTO intake_idempotency (key, request_hash, application_id, created_at)
          VALUES (:key, :requestHash, :applicationId, NOW())
          ON CONFLICT (key) DO NOTHING
          """,
      nativeQuery = true)
  int insertIfAbsent(
      @Param("key") String key,
      @Param("requestHash") String requestHash,
      @Param("applicationId") UUID applicationId);
}
