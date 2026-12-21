package ru.yandex.masterbot.adapter.persistence.adapter;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Collection;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.adapter.persistence.entity.EvaluationJobEntity;
import ru.yandex.masterbot.adapter.persistence.repository.EvaluationJobJpaRepository;
import ru.yandex.masterbot.application.evaluation.EvaluationJob;
import ru.yandex.masterbot.domain.evaluation.EvaluationJobStatus;
import ru.yandex.masterbot.port.out.EvaluationJobRepository;

/** Persistence-адаптер для работы с заданиями оценки. */
@Repository
@RequiredArgsConstructor
public class EvaluationJobRepositoryAdapter implements EvaluationJobRepository {

  private final EvaluationJobJpaRepository evaluationJobJpaRepository;
  private final ObjectMapper objectMapper;

  @Override
  public boolean existsByApplicationIdAndStatusIn(
      UUID applicationId, Collection<EvaluationJobStatus> statuses) {
    return evaluationJobJpaRepository.existsByApplicationIdAndStatusIn(applicationId, statuses);
  }

  @Override
  @Transactional
  public void save(EvaluationJob job) {
    EvaluationJobEntity entity =
        EvaluationJobEntity.builder()
            .id(job.id())
            .applicationId(job.applicationId())
            .status(job.status())
            .attempts(job.attempts())
            .nextAttemptAt(job.nextAttemptAt())
            .lockedAt(job.lockedAt())
            .lockedBy(job.lockedBy())
            .lastError(job.lastError())
            .completedAt(job.completedAt())
            .requestPayload(objectMapper.valueToTree(job.requestPayload()))
            .build();

    evaluationJobJpaRepository.saveAndFlush(entity);
  }

  @Override
  public int failExpiredJobs(Instant now, Instant deadline) {
    return evaluationJobJpaRepository.failExpiredJobs(now, deadline);
  }
}
