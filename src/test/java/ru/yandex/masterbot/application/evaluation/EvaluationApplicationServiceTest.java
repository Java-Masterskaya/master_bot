package ru.yandex.masterbot.application.evaluation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.yandex.masterbot.application.evaluation.exception.ApplicationNotFoundException;
import ru.yandex.masterbot.application.evaluation.exception.EvaluationAlreadyRunningException;
import ru.yandex.masterbot.application.evaluation.model.ApplicationEvaluationData;
import ru.yandex.masterbot.application.outbox.OutboxWriter;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.evaluation.EvaluationJobStatus;
import ru.yandex.masterbot.port.out.ApplicationEvaluationDataRepository;
import ru.yandex.masterbot.port.out.EvaluationJobRepository;

@ExtendWith(MockitoExtension.class)
class EvaluationApplicationServiceTest {

  private static final Instant NOW = Instant.parse("2026-11-24T10:00:00Z");

  @Mock private EvaluationJobRepository evaluationJobRepository;

  @Mock private ApplicationEvaluationDataRepository applicationRepository;

  @Mock private OutboxWriter outboxWriter;

  @Mock private AppProperties appProperties;

  private EvaluationApplicationService service;

  private final UUID applicationId = UUID.randomUUID();

  private Clock clock;

  @BeforeEach
  void setUp() {
    clock = Clock.fixed(NOW, java.time.ZoneOffset.UTC);

    when(appProperties.evaluation()).thenReturn(new AppProperties.Evaluation(true));

    service =
        new EvaluationApplicationService(
            evaluationJobRepository, applicationRepository, outboxWriter, appProperties, clock);
  }

  @Test
  @DisplayName("Создаёт новое задание, если заявка существует и активной оценки нет")
  void shouldCreateEvaluationJob() {
    // Arrange
    ApplicationEvaluationData application = createApplication();

    when(applicationRepository.findById(applicationId)).thenReturn(Optional.of(application));

    when(evaluationJobRepository.existsByApplicationIdAndStatusIn(
            applicationId,
            Set.of(
                EvaluationJobStatus.PENDING,
                EvaluationJobStatus.RUNNING,
                EvaluationJobStatus.RETRY)))
        .thenReturn(false);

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
    // Arrange
    when(applicationRepository.findById(applicationId)).thenReturn(Optional.empty());

    // Act & Assert
    assertThrows(
        ApplicationNotFoundException.class, () -> service.restartEvaluation(applicationId));

    verifyNoInteractions(evaluationJobRepository);
  }

  @ParameterizedTest
  @EnumSource(
      value = EvaluationJobStatus.class,
      names = {"PENDING", "RUNNING", "RETRY"})
  @DisplayName("Выбрасывает конфликт, если уже есть активное задание")
  void shouldThrowWhenActiveEvaluationExists(EvaluationJobStatus activeStatus) {
    // Arrange
    when(applicationRepository.findById(applicationId))
        .thenReturn(Optional.of(createApplication()));

    when(evaluationJobRepository.existsByApplicationIdAndStatusIn(
            eq(applicationId), anyCollection()))
        .thenReturn(true);

    // Act & Assert
    assertThrows(
        EvaluationAlreadyRunningException.class, () -> service.restartEvaluation(applicationId));

    verify(evaluationJobRepository, never()).save(any());
  }

  @Test
  @DisplayName("Не проверяет наличие активного задания, если заявка отсутствует")
  void shouldNotCheckActiveJobWhenApplicationNotFound() {
    // Arrange
    when(applicationRepository.findById(applicationId)).thenReturn(Optional.empty());

    // Act
    assertThrows(
        ApplicationNotFoundException.class, () -> service.restartEvaluation(applicationId));

    // Assert
    verifyNoInteractions(evaluationJobRepository);
  }

  @Test
  @DisplayName("Не создаёт задание, если оценка отключена")
  void shouldSkipEvaluationWhenDisabled() {
    when(appProperties.evaluation()).thenReturn(new AppProperties.Evaluation(false));

    service.restartEvaluation(applicationId);

    verifyNoInteractions(applicationRepository, evaluationJobRepository, outboxWriter);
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
}
