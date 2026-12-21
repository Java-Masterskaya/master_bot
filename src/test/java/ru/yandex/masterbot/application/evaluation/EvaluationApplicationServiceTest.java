package ru.yandex.masterbot.application.evaluation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import ru.yandex.masterbot.application.evaluation.exception.ApplicationNotFoundException;
import ru.yandex.masterbot.application.evaluation.exception.EvaluationAlreadyRunningException;
import ru.yandex.masterbot.application.evaluation.exception.EvaluationDisabledException;
import ru.yandex.masterbot.application.evaluation.model.ApplicationEvaluationData;
import ru.yandex.masterbot.application.outbox.OutboxWriter;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.evaluation.EvaluationJobStatus;
import ru.yandex.masterbot.port.out.ApplicationEvaluationDataRepository;
import ru.yandex.masterbot.port.out.EvaluationJobRepository;

@ExtendWith(MockitoExtension.class)
class EvaluationApplicationServiceTest {

  private static final Instant NOW = Instant.parse("2026-11-24T10:00:00Z");

  private static final String ACTIVE_JOB_CONSTRAINT = "uq_evaluation_jobs_active_application";

  @Mock private EvaluationJobRepository evaluationJobRepository;

  @Mock private ApplicationEvaluationDataRepository applicationRepository;

  @Mock private OutboxWriter outboxWriter;

  private AppProperties appProperties;

  private EvaluationApplicationService service;

  private final UUID applicationId = UUID.randomUUID();

  private Clock clock;

  @BeforeEach
  void setUp() {
    clock = Clock.fixed(NOW, java.time.ZoneOffset.UTC);
  }

  @Test
  @DisplayName("Создаёт новое задание, если заявка существует и активной оценки нет")
  void shouldCreateEvaluationJob() {
    // Arrange
    createService(true);

    ApplicationEvaluationData application = createApplication();

    when(applicationRepository.findById(applicationId)).thenReturn(Optional.of(application));

    doAnswer(invocation -> null).when(evaluationJobRepository).save(any(EvaluationJob.class));

    // Act
    service.restartEvaluation(applicationId);

    // Assert
    ArgumentCaptor<EvaluationJob> captor = ArgumentCaptor.forClass(EvaluationJob.class);

    verify(evaluationJobRepository).save(captor.capture());

    EvaluationJob savedJob = captor.getValue();

    assertNotNull(savedJob.id());
    assertEquals(applicationId, savedJob.applicationId());
    assertEquals(EvaluationJobStatus.PENDING, savedJob.status());
    assertEquals(0, savedJob.attempts());
    assertEquals(NOW, savedJob.nextAttemptAt());

    assertNotNull(savedJob.requestPayload());
    assertEquals("1.0", savedJob.requestPayload().schemaVersion());
    assertEquals(savedJob.id(), savedJob.requestPayload().jobId());
    assertEquals(applicationId, savedJob.requestPayload().applicationId());
    assertNotNull(savedJob.requestPayload().text());

    assertEquals(false, savedJob.requestPayload().text().contains("Иван Иванов"));

    verify(outboxWriter)
        .enqueuePayload(
            eq("evaluation.requested"),
            any(EvaluationRequest.class),
            eq("evaluation.requested:" + savedJob.id()));
  }

  @Test
  @DisplayName("Выбрасывает исключение, если заявка не найдена")
  void shouldThrowWhenApplicationNotFound() {

    createService(true);

    // Arrange
    when(applicationRepository.findById(applicationId)).thenReturn(Optional.empty());

    // Act & Assert
    assertThrows(
        ApplicationNotFoundException.class, () -> service.restartEvaluation(applicationId));

    verifyNoInteractions(evaluationJobRepository);
  }

  @Test
  @DisplayName("Выбрасывает конфликт, если уже существует активное задание")
  void shouldThrowWhenActiveEvaluationExists() {
    // Arrange
    createService(true);

    when(applicationRepository.findById(applicationId))
        .thenReturn(Optional.of(createApplication()));

    doThrow(activeJobConstraintViolation())
        .when(evaluationJobRepository)
        .save(any(EvaluationJob.class));

    // Act & Assert
    assertThrows(
        EvaluationAlreadyRunningException.class, () -> service.restartEvaluation(applicationId));

    verify(evaluationJobRepository).save(any(EvaluationJob.class));
    verifyNoInteractions(outboxWriter);
  }

  @Test
  @DisplayName("Повторно выбрасывает постороннее нарушение ограничения БД")
  void shouldRethrowUnrelatedDataIntegrityViolation() {
    // Arrange
    createService(true);

    when(applicationRepository.findById(applicationId))
        .thenReturn(Optional.of(createApplication()));

    DataIntegrityViolationException exception =
        new DataIntegrityViolationException(
            "Another constraint violation",
            new SQLException("duplicate key violates another constraint", "23505"));

    doThrow(exception).when(evaluationJobRepository).save(any(EvaluationJob.class));

    // Act
    DataIntegrityViolationException actual =
        assertThrows(
            DataIntegrityViolationException.class, () -> service.restartEvaluation(applicationId));

    // Assert
    assertSame(exception, actual);
    verifyNoInteractions(outboxWriter);
  }

  @Test
  @DisplayName("Не проверяет наличие активного задания, если заявка отсутствует")
  void shouldNotCheckActiveJobWhenApplicationNotFound() {

    createService(true);

    // Arrange
    when(applicationRepository.findById(applicationId)).thenReturn(Optional.empty());

    // Act
    assertThrows(
        ApplicationNotFoundException.class, () -> service.restartEvaluation(applicationId));

    // Assert
    verifyNoInteractions(evaluationJobRepository);
  }

  @Test
  @DisplayName("Выбрасывает исключение, если оценка отключена")
  void shouldThrowWhenEvaluationDisabled() {
    // Arrange
    when(applicationRepository.findById(applicationId))
        .thenReturn(Optional.of(createApplication()));

    // Arrange
    createService(false);

    when(applicationRepository.findById(applicationId))
        .thenReturn(Optional.of(createApplication()));

    // Act & Assert
    assertThrows(EvaluationDisabledException.class, () -> service.restartEvaluation(applicationId));

    verify(evaluationJobRepository, never()).save(any());
    verifyNoInteractions(outboxWriter);
  }

  @Test
  @DisplayName("Проверяет существование заявки до проверки флага оценки")
  void shouldThrowApplicationNotFoundWhenEvaluationDisabled() {

    createService(false);

    // Arrange
    when(applicationRepository.findById(applicationId)).thenReturn(Optional.empty());

    // Act & Assert
    assertThrows(
        ApplicationNotFoundException.class, () -> service.restartEvaluation(applicationId));

    verifyNoInteractions(evaluationJobRepository, outboxWriter);
  }

  private AppProperties createAppProperties(boolean enabled) {
    return new AppProperties(
        null, null, null, null, null, null, null, new AppProperties.Evaluation(enabled));
  }

  private DataIntegrityViolationException activeJobConstraintViolation() {
    return new DataIntegrityViolationException(
        "Active evaluation already exists",
        new SQLException(
            "duplicate key violates unique constraint \"" + ACTIVE_JOB_CONSTRAINT + "\"", "23505"));
  }

  private ApplicationEvaluationData createApplication() {
    return new ApplicationEvaluationData(
        applicationId,
        "CRM для отдела продаж",
        "ООО Ромашка",
        "Система управления продажами",
        "Рабочий MVP",
        "Java 21, Spring Boot",
        "До конца года",
        "Иван Иванов");
  }

  private void createService(boolean evaluationEnabled) {
    appProperties = createAppProperties(evaluationEnabled);

    service =
        new EvaluationApplicationService(
            evaluationJobRepository, applicationRepository, outboxWriter, appProperties, clock);
  }
}
