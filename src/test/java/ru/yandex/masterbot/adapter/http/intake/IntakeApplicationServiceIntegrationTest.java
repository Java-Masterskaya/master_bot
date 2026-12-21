package ru.yandex.masterbot.adapter.http.intake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.transaction.Transactional;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import ru.yandex.masterbot.adapter.persistence.entity.IdempotencyEntity;
import ru.yandex.masterbot.adapter.persistence.repository.ApplicationJpaRepository;
import ru.yandex.masterbot.adapter.persistence.repository.IntakeIdempotencyJpaRepository;
import ru.yandex.masterbot.adapter.persistence.repository.OutboxJpaRepository;
import ru.yandex.masterbot.application.application.ApplicationService;
import ru.yandex.masterbot.application.channel.ChannelRegistry;
import ru.yandex.masterbot.application.intake.IdempotencyConflictException;
import ru.yandex.masterbot.application.intake.IntakeApplicationService;
import ru.yandex.masterbot.application.intake.IntakeIdempotencyStore;
import ru.yandex.masterbot.application.intake.OutboxStore;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.channel.Button;
import ru.yandex.masterbot.domain.requester.Requester;
import ru.yandex.masterbot.test.AbstractIntegrationTest;
import ru.yandex.masterbot.testing.FakeMessenger;

class IntakeApplicationServiceIntegrationTest extends AbstractIntegrationTest {
  @MockitoBean private ChannelRegistry notificationChannels;

  @Autowired private OutboxStore outboxStore;
  @Autowired private JdbcTemplate jdbcTemplate;

  private static final String BODY =
      """
      {
      	"projectName": "CRM",
      	"customerOrganization": "ООО Ромашка",
      	"productDescription": "Автоматизация работы отдела продаж",
      	"expectedResultMvp": "Работающий MVP CRM с базовыми сделками",
      	"techStackRequirements": "Java, Spring Boot, PostgreSQL",
      	"deadlineText": "3 месяца",
      	"customerContact": "manager@example.com"
      }
      """;

  @Autowired private IntakeApplicationService intakeService;
  @Autowired private ApplicationJpaRepository applicationRepository;
  @Autowired private ApplicationService applicationService;
  @Autowired private IntakeIdempotencyJpaRepository idempotencyRepository;
  @Autowired private IntakeIdempotencyStore idempotencyStore;
  @Autowired private OutboxJpaRepository outboxRepository;
  @Autowired private ObjectMapper objectMapper;

  @BeforeEach
  void clean() {
    when(notificationChannels.capabilities(any()))
        .thenAnswer(invocation -> new FakeMessenger(invocation.getArgument(0)));
    outboxRepository.deleteAll();
    idempotencyRepository.deleteAll();
    applicationRepository.deleteAll();
  }

  private static Brief brief() {
    Map<BriefField, String> answers = new EnumMap<>(BriefField.class);
    answers.put(BriefField.PROJECT_NAME, "CRM");
    answers.put(BriefField.CUSTOMER_ORGANIZATION, "ООО Ромашка");
    answers.put(BriefField.PRODUCT_DESCRIPTION, "Автоматизация работы отдела продаж");
    answers.put(BriefField.EXPECTED_RESULT_MVP, "Работающий MVP CRM с базовыми сделками");
    answers.put(BriefField.TECH_STACK_REQUIREMENTS, "Java, Spring Boot, PostgreSQL");
    answers.put(BriefField.DEADLINE_TEXT, "3 месяца");
    answers.put(BriefField.CUSTOMER_CONTACT, "manager@example.com");
    return new Brief(answers);
  }

  private static Requester requester() {
    return new Requester("LANDING", null, null, "ООО Ромашка");
  }

  @Test
  void repeatedRequestCreatesSingleApplicationAndSingleOutboxMessage() throws Exception {
    JsonNode body = objectMapper.readTree(BODY);

    var first = intakeService.accept("key-1", body, brief(), requester());
    var second = intakeService.accept("key-1", body, brief(), requester());

    assertThat(first.created()).isTrue();
    assertThat(second.created()).isFalse();
    assertThat(second.application().id()).isEqualTo(first.application().id());

    assertThat(applicationRepository.count()).isEqualTo(1);
    assertThat(outboxRepository.count()).isEqualTo(1);
    assertThat(jdbcTemplate.queryForList("SELECT idempotency_key FROM outbox", String.class))
        .containsExactly("application:" + first.application().id() + ":created:managers");
    assertThat(jdbcTemplate.queryForObject("SELECT recipient FROM outbox", String.class))
        .isEqualTo("test-managers-chat");
  }

  @Test
  void sameKeyDifferentBodyThrowsConflict() throws Exception {
    JsonNode body1 = objectMapper.readTree(BODY);
    JsonNode body2 =
        objectMapper.readTree(BODY.replace("\"projectName\": \"CRM\"", "\"projectName\": \"ERP\""));

    intakeService.accept("key-2", body1, brief(), requester());

    assertThatThrownBy(() -> intakeService.accept("key-2", body2, brief(), requester()))
        .isInstanceOf(IdempotencyConflictException.class);

    assertThat(applicationRepository.count()).isEqualTo(1);
  }

  @Test
  void cleanupDeletesKeysOlderThanSevenDays() {
    Application app = applicationService.create(brief(), "LANDING", requester(), Map.of());

    idempotencyRepository.save(
        new IdempotencyEntity(
            "old-key", "hash", app.id(), Instant.now().minus(Duration.ofDays(8))));
    idempotencyRepository.flush();

    int deleted = idempotencyStore.deleteOlderThan(Instant.now().minus(Duration.ofDays(7)));

    assertThat(deleted).isEqualTo(1);
    assertThat(idempotencyRepository.findById("old-key")).isEmpty();
  }

  @Test
  void concurrentSameKeyCreatesSingleApplication() throws Exception {
    JsonNode body = objectMapper.readTree(BODY);

    CountDownLatch start = new CountDownLatch(1);

    try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
      Future<IntakeApplicationService.Result> f1 =
          executor.submit(() -> {
            start.await();
            return intakeService.accept("race-key", body, brief(), requester());
          });
      Future<IntakeApplicationService.Result> f2 =
          executor.submit(() -> {
            start.await();
            return intakeService.accept("race-key", body, brief(), requester());
          });

      start.countDown();

      var r1 = f1.get(20, TimeUnit.SECONDS);
      var r2 = f2.get(20, TimeUnit.SECONDS);

      assertThat(applicationRepository.count()).isEqualTo(1);
      assertThat(r1.application().id()).isEqualTo(r2.application().id());
      assertThat(idempotencyRepository.count()).isEqualTo(1);
    }
  }

  @Test
  @Transactional
  void savesButtonsAndDoesNotDuplicateOutboxMessage() throws Exception {
    String idempotencyKey = "dialog:test:user-1:review";

    List<List<Button>> buttons =
        List.of(
            List.of(new Button("submit", "Отправить", "5"), new Button("edit", "Исправить", "5")),
            List.of(new Button("cancel", "Отмена", "5")));

    outboxStore.save(
        "DIALOG_MESSAGE", "TELEGRAM", "chat-1", "Проверьте сводку брифа", buttons, idempotencyKey);

    outboxStore.save(
        "DIALOG_MESSAGE", "TELEGRAM", "chat-1", "Проверьте сводку брифа", buttons, idempotencyKey);

    String buttonsJson =
        jdbcTemplate.queryForObject(
            "SELECT buttons::text FROM outbox WHERE idempotency_key = ?",
            String.class,
            idempotencyKey);

    JsonNode savedButtons = objectMapper.readTree(buttonsJson);

    assertThat(savedButtons).hasSize(2);
    assertThat(savedButtons.get(0)).hasSize(2);
    assertThat(savedButtons.get(0).get(0).get("actionId").asText()).isEqualTo("submit");
    assertThat(savedButtons.get(0).get(0).get("title").asText()).isEqualTo("Отправить");
    assertThat(savedButtons.get(0).get(0).get("payload").asText()).isEqualTo("5");
    assertThat(savedButtons.get(1).get(0).get("actionId").asText()).isEqualTo("cancel");

    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox WHERE idempotency_key = ?",
                Long.class,
                idempotencyKey))
        .isEqualTo(1L);
  }
}
