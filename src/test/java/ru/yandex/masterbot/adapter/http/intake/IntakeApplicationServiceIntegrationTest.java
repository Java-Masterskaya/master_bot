package ru.yandex.masterbot.application.intake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import ru.yandex.masterbot.AbstractIntegrationTest;
import ru.yandex.masterbot.adapter.persistence.entity.IdempotencyEntity;
import ru.yandex.masterbot.adapter.persistence.repository.ApplicationJpaRepository;
import ru.yandex.masterbot.adapter.persistence.repository.IntakeIdempotencyJpaRepository;
import ru.yandex.masterbot.adapter.persistence.repository.OutboxJpaRepository;
import ru.yandex.masterbot.application.Brief;
import ru.yandex.masterbot.application.Requester;
import ru.yandex.masterbot.application.application.ApplicationService;
import ru.yandex.masterbot.domain.Application;

class IntakeApplicationServiceIntegrationTest extends AbstractIntegrationTest {

  private static final String BODY =
      """
      {"description":"Нужно создать CRM для автоматизации работы отдела продаж.",
      "customerContact":"manager@example.com"}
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
    outboxRepository.deleteAll();
    idempotencyRepository.deleteAll();
    applicationRepository.deleteAll();
  }

  private static Brief brief() {
    return new Brief(
        "CRM", "ООО Ромашка", "Автоматизация", "Нужно создать CRM", "Java", null, "3 месяца");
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
  }

  @Test
  void sameKeyDifferentBodyThrowsConflict() throws Exception {
    JsonNode body1 = objectMapper.readTree(BODY);
    JsonNode body2 = objectMapper.readTree(BODY.replace("CRM", "ERP"));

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
}
