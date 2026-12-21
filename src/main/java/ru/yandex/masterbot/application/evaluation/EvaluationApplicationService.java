package ru.yandex.masterbot.application.evaluation;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.application.evaluation.exception.ApplicationNotFoundException;
import ru.yandex.masterbot.application.evaluation.exception.EvaluationAlreadyRunningException;
import ru.yandex.masterbot.application.evaluation.model.ApplicationEvaluationData;
import ru.yandex.masterbot.domain.evaluation.EvaluationJobStatus;
import ru.yandex.masterbot.port.out.ApplicationEvaluationDataRepository;
import ru.yandex.masterbot.port.out.EvaluationJobRepository;

/** Сервис управления заданиями оценки заявок. */
@Service
@RequiredArgsConstructor
public class EvaluationApplicationService {

  private static final String SCHEMA_VERSION = "1.0";

  private static final String ACTIVE_JOB_CONSTRAINT = "uq_evaluation_jobs_active_application";

  private static final Set<EvaluationJobStatus> ACTIVE_STATUSES =
      Set.of(EvaluationJobStatus.PENDING, EvaluationJobStatus.RUNNING, EvaluationJobStatus.RETRY);

  private final EvaluationJobRepository evaluationJobRepository;
  private final ApplicationEvaluationDataRepository applicationRepository;
  private final Clock clock;

  /**
   * Создаёт новое задание оценки для заявки.
   *
   * @param applicationId идентификатор заявки
   * @throws ApplicationNotFoundException если заявка не найдена
   * @throws EvaluationAlreadyRunningException если уже есть активное задание
   */
  @Transactional
  public void restartEvaluation(UUID applicationId) {
    ApplicationEvaluationData application =
        applicationRepository
            .findById(applicationId)
            .orElseThrow(() -> new ApplicationNotFoundException(applicationId));

    if (evaluationJobRepository.existsByApplicationIdAndStatusIn(applicationId, ACTIVE_STATUSES)) {
      throw new EvaluationAlreadyRunningException(applicationId);
    }

    Instant now = clock.instant();
    UUID jobId = UUID.randomUUID();

    EvaluationRequest request =
        new EvaluationRequest(
            SCHEMA_VERSION, jobId, applicationId, createEvaluationText(application));

    EvaluationJob job =
        EvaluationJob.builder()
            .id(jobId)
            .applicationId(applicationId)
            .status(EvaluationJobStatus.PENDING)
            .attempts(0)
            .nextAttemptAt(now)
            .requestPayload(request)
            .build();

    try {
      evaluationJobRepository.save(job);
    } catch (DataIntegrityViolationException exception) {
      if (isActiveJobConstraintViolation(exception)) {
        throw new EvaluationAlreadyRunningException(applicationId);
      }
      throw exception;
    }
  }

  private String createEvaluationText(ApplicationEvaluationData application) {
    return """
    Проект: %s

    Организация-заказчик: %s

    Описание продукта и решаемой задачи:
    %s

    Ожидаемый результат (MVP):
    %s

    Технологический стек и ограничения:
    %s

    Сроки и дедлайны:
    %s

    Контакт заказчика:
    %s
    """
        .formatted(
            valueOrEmpty(application.projectName()),
            valueOrEmpty(application.customerOrganization()),
            valueOrEmpty(application.productDescription()),
            valueOrEmpty(application.expectedResultMvp()),
            valueOrEmpty(application.techStackRequirements()),
            valueOrEmpty(application.deadlineText()),
            valueOrEmpty(application.customerContact()))
        .strip();
  }

  private String valueOrEmpty(String value) {
    return value == null ? "" : value;
  }

  private boolean isActiveJobConstraintViolation(Throwable exception) {
    Throwable cause = exception;

    while (cause != null) {
      if (cause instanceof SQLException sqlException
          && "23505".equals(sqlException.getSQLState())
          && sqlException.getMessage() != null
          && sqlException.getMessage().contains(ACTIVE_JOB_CONSTRAINT)) {
        return true;
      }

      cause = cause.getCause();
    }

    return false;
  }
}
