package ru.yandex.masterbot.application.evaluation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import ru.yandex.masterbot.adapter.persistence.entity.EvaluationJobEntity;
import ru.yandex.masterbot.adapter.persistence.repository.ApplicationJpaRepository;
import ru.yandex.masterbot.adapter.persistence.repository.EvaluationJobJpaRepository;
import ru.yandex.masterbot.adapter.persistence.repository.StatusHistoryJpaRepository;
import ru.yandex.masterbot.application.application.ApplicationService;
import ru.yandex.masterbot.application.evaluation.exception.EvaluationAlreadyRunningException;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.evaluation.EvaluationJobStatus;
import ru.yandex.masterbot.domain.requester.Requester;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

/**
 * Интеграционные тесты запуска оценки заявок.
 *
 * <p>Проверяют создание заданий и защиту от конкурентного запуска на уровне PostgreSQL.
 */
@TestPropertySource(properties = "app.evaluation.enabled=true")
class EvaluationApplicationServiceIntegrationTest extends AbstractIntegrationTest {

  @Autowired private EvaluationApplicationService evaluationService;

  @Autowired private ApplicationService applicationService;

  @Autowired private ApplicationJpaRepository applicationRepository;

  @Autowired private EvaluationJobJpaRepository evaluationRepository;

  @Autowired private StatusHistoryJpaRepository historyRepository;

  @Autowired private JdbcClient jdbc;

  @MockitoSpyBean private EvaluationJobJpaRepository evaluationRepositorySpy;

  @BeforeEach
  void cleanDatabase() {

    jdbc.sql("DELETE FROM outbox WHERE event_type = 'evaluation.requested'").update();

    // Сначала удаляем задания, ссылающиеся на заявки.
    evaluationRepository.deleteAll();

    // Затем историю и сами заявки.
    historyRepository.deleteAll();
    applicationRepository.deleteAll();
  }

  @Test
  @DisplayName("Создаёт задание оценки для существующей заявки")
  void shouldCreateEvaluationJob() {
    Application application = createApplication();

    evaluationService.restartEvaluation(application.id());

    var jobs = evaluationRepository.findAll();

    assertEquals(1, jobs.size());

    EvaluationJobEntity job = jobs.getFirst();

    assertNotNull(job.getId());
    assertEquals(application.id(), job.getApplicationId());
    assertEquals(EvaluationJobStatus.PENDING, job.getStatus());
    assertEquals(0, job.getAttempts());
  }

  @Test
  @DisplayName("Не создаёт повторное задание при наличии активного")
  void shouldNotCreateSecondActiveEvaluation() {
    Application application = createApplication();

    evaluationService.restartEvaluation(application.id());

    assertThrows(
        EvaluationAlreadyRunningException.class,
        () -> evaluationService.restartEvaluation(application.id()));

    assertEquals(1, evaluationRepository.count());
  }

  @Test
  @DisplayName("Позволяет создать новое задание после завершения предыдущего")
  void shouldAllowNewEvaluationAfterPreviousCompleted() {
    Application application = createApplication();

    evaluationService.restartEvaluation(application.id());

    EvaluationJobEntity job = evaluationRepository.findAll().getFirst();

    // Завершённое задание больше не считается активным.
    jdbc.sql(
            """
            UPDATE evaluation_jobs
            SET status = 'COMPLETED',
            		completed_at = now(),
            		updated_at = now()
            WHERE id = :id
            """)
        .param("id", job.getId())
        .update();

    evaluationService.restartEvaluation(application.id());

    assertEquals(2, evaluationRepository.count());

    long activeJobs = countActiveJobs(application.id());

    assertEquals(1, activeJobs);
  }

  @Test
  @DisplayName("При конкурентном запуске создаётся только одно активное задание")
  void concurrentEvaluationStartsAllowOnlyOneJob() throws Exception {
    Application application = createApplication();

    CountDownLatch bothChecked = new CountDownLatch(2);

    /*
     * Оба потока выполняют проверку наличия активного задания непосредственно
     * в PostgreSQL. После проверки ждут друг друга.
     *
     * Благодаря этому оба потока гарантированно получают false,
     * прежде чем любой из них начнёт сохранять новое задание.
     *
     * Проверка выполняется через JdbcClient, поскольку метод репозитория
     * является абстрактным и Mockito не может вызвать его через callRealMethod().
     */
    doAnswer(
            invocation -> {
              UUID checkedApplicationId = invocation.getArgument(0);

              boolean exists =
                  jdbc.sql(
                          """
                          SELECT EXISTS (
                          		SELECT 1
                          		FROM evaluation_jobs
                          		WHERE application_id = ?
                          			AND status IN ('PENDING', 'RUNNING', 'RETRY')
                          )
                          """)
                      .param(checkedApplicationId)
                      .query(Boolean.class)
                      .single();

              if (application.id().equals(checkedApplicationId)) {
                bothChecked.countDown();

                if (!bothChecked.await(10, TimeUnit.SECONDS)) {
                  throw new AssertionError("Both threads did not complete active evaluation check");
                }
              }

              return exists;
            })
        .when(evaluationRepositorySpy)
        .existsByApplicationIdAndStatusIn(eq(application.id()), anyCollection());

    @SuppressWarnings("resource")
    ExecutorService executor = Executors.newFixedThreadPool(2);

    try {
      Future<?> first =
          executor.submit(() -> evaluationService.restartEvaluation(application.id()));

      Future<?> second =
          executor.submit(() -> evaluationService.restartEvaluation(application.id()));

      int successfulStarts = 0;
      int conflicts = 0;

      for (Future<?> future : List.of(first, second)) {
        try {
          future.get(20, TimeUnit.SECONDS);
          successfulStarts++;
        } catch (ExecutionException exception) {
          if (hasEvaluationConflict(exception)) {
            conflicts++;
          } else {
            throw new AssertionError(
                "Unexpected exception during concurrent evaluation start", exception);
          }
        }
      }

      // Один запрос создаёт задание, второй получает конфликт.
      assertEquals(1, successfulStarts);
      assertEquals(1, conflicts);

      // В БД должно остаться ровно одно активное задание.
      assertEquals(1, countActiveJobs(application.id()));
      assertEquals(1, evaluationRepository.count());

    } finally {
      executor.shutdownNow();
    }
  }

  /** Создаёт заявку для интеграционных тестов. */
  private Application createApplication() {
    return applicationService.create(
        sampleBrief(), "TELEMOST", new Requester("TELEMOST", "user-123", "chat-456", "Иван"));
  }

  /** Считает активные задания оценки для заявки непосредственно в PostgreSQL. */
  private long countActiveJobs(UUID applicationId) {
    return jdbc.sql(
            """
            SELECT COUNT(*)
            FROM evaluation_jobs
            WHERE application_id = ?
            	AND status IN ('PENDING', 'RUNNING', 'RETRY')
            """)
        .param(applicationId)
        .query(Long.class)
        .single();
  }

  /** Проверяет, содержится ли конфликт запуска оценки в цепочке исключений. */
  private boolean hasEvaluationConflict(Throwable throwable) {
    Throwable current = throwable;

    while (current != null) {
      if (current instanceof EvaluationAlreadyRunningException) {
        return true;
      }

      current = current.getCause();
    }

    return false;
  }

  /** Тестовый бриф с валидными значениями по всем обязательным полям. */
  private static Brief sampleBrief() {
    return new Brief(
        Map.of(
            BriefField.PROJECT_NAME,
            "Разработать CRM",
            BriefField.CUSTOMER_ORGANIZATION,
            "Отдел продаж",
            BriefField.PRODUCT_DESCRIPTION,
            "CRM-система для автоматизации обработки заявок отдела продаж",
            BriefField.EXPECTED_RESULT_MVP,
            "MVP: учёт заявок и базовая воронка продаж",
            BriefField.TECH_STACK_REQUIREMENTS,
            "Интеграция с телефонией",
            BriefField.DEADLINE_TEXT,
            "3 месяца",
            BriefField.CUSTOMER_CONTACT,
            "ivan@example.com"));
  }
}
