package ru.yandex.masterbot.adapter.persistence.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.yandex.masterbot.adapter.persistence.entity.EvaluationJobEntity;
import ru.yandex.masterbot.domain.evaluation.EvaluationJobStatus;

/**
 * JPA-репозиторий для работы с заданиями оценки заявок.
 *
 * <p>Используется для поиска заданий и проверки наличия активной оценки.
 */
public interface EvaluationJobJpaRepository extends JpaRepository<EvaluationJobEntity, UUID> {

  /**
   * Проверяет, существует ли активное задание оценки для заявки.
   *
   * <p>Активными считаются задания в статусах PENDING, RUNNING и RETRY.
   */
  boolean existsByApplicationIdAndStatusIn(
      UUID applicationId, Collection<EvaluationJobStatus> statuses);

  /**
   * Переводит активные задания оценки без результата в FAILED.
   *
   * @param now текущее время
   * @param deadline крайний срок выполнения задания
   * @return количество завершённых по таймауту заданий
   */
  @Modifying
  @Query(
      value =
          """
          UPDATE evaluation_jobs
          SET status = 'FAILED',
              updated_at = :now,
              locked_at = NULL,
              locked_by = NULL,
              last_error = 'Evaluation timeout'
          WHERE status IN ('PENDING', 'RUNNING', 'RETRY')
            AND COALESCE(locked_at, created_at) < :deadline
          """,
      nativeQuery = true)
  int failExpiredJobs(@Param("now") Instant now, @Param("deadline") Instant deadline);
}
