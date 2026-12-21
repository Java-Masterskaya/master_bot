package ru.yandex.masterbot.application.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.yandex.masterbot.application.application.ApplicationCreated;
import ru.yandex.masterbot.application.application.ApplicationService;
import ru.yandex.masterbot.application.application.StatusChanged;
import ru.yandex.masterbot.application.channel.ChannelRegistry;
import ru.yandex.masterbot.application.outbox.OutboxWriter;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.domain.requester.Requester;
import ru.yandex.masterbot.port.NotificationOutbox;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

@TestPropertySource(
    properties = {"app.channels.telegram.enabled=false", "app.channels.yandex360.enabled=false"})
class ApplicationNotificationIntegrationTest extends AbstractIntegrationTest {
  @Autowired private ApplicationService applications;
  @Autowired private ApplicationEventPublisher events;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private ChannelRegistry channels;
  @Autowired private NotificationOutbox outbox;
  @MockitoSpyBean private OutboxWriter writer;
  private final Requester requester = new Requester("telegram", "user", "requester-chat", "Name");

  @BeforeEach
  void setUp() {
    jdbc.update("DELETE FROM outbox");
  }

  @Test
  void commitsCreateAndTransitionAndDeduplicatesRepeatedEventsWithDisabledChannels() {
    OutboxWriter writerTarget = AopTestUtils.getUltimateTargetObject(writer);
    assertThat(channels.contains(Channel.TELEGRAM)).isFalse();
    assertThat(channels.contains(Channel.YANDEX360)).isFalse();
    Application created = applications.create(NotificationTestData.brief(), "DIALOG", requester);
    assertThat(keys(created.id()))
        .containsExactlyInAnyOrder(
            "application:" + created.id() + ":created:requester",
            "application:" + created.id() + ":created:managers");
    final Application changed =
        applications.transition(
            created.id(), ApplicationStatus.IN_REVIEW, "manager", "Private comment");
    assertThat(keys(created.id())).hasSize(4);
    verify(writerTarget, times(4)).enqueue(anyString(), any(OutgoingMessage.class));
    assertThat(applications.findById(created.id()).orElseThrow().status())
        .isEqualTo(ApplicationStatus.IN_REVIEW);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM application_status_history WHERE application_id = ?",
                Integer.class,
                created.id()))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT text FROM outbox WHERE idempotency_key = ?",
                String.class,
                "application:" + created.id() + ":status:1:requester"))
        .contains("Private comment");
    assertThat(
            jdbc.queryForObject(
                "SELECT text FROM outbox WHERE idempotency_key = ?",
                String.class,
                "application:" + created.id() + ":status:1:managers"))
        .doesNotContain("Private comment");
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(status -> {
          events.publishEvent(
              new ApplicationCreated(
                  created.id(),
                  created.number(),
                  "DIALOG",
                  NotificationTestData.brief(),
                  requester));
          events.publishEvent(
              new StatusChanged(
                  changed.id(),
                  changed.number(),
                  changed.status(),
                  "Private comment",
                  changed.version(),
                  requester));
        });
    assertThat(keys(created.id())).hasSize(4);
    verify(writerTarget, times(8)).enqueue(anyString(), any(OutgoingMessage.class));
  }

  @Test
  void keepsFullLongCommentInHistoryWhileLimitingRequesterNotification() {
    Application created = applications.create(NotificationTestData.brief(), "DIALOG", requester);
    String comment = "😀".repeat(5000);
    applications.transition(created.id(), ApplicationStatus.IN_REVIEW, "manager", comment);
    assertThat(
            jdbc.queryForObject(
                "SELECT reason FROM application_status_history WHERE application_id = ?",
                String.class,
                created.id()))
        .isEqualTo(comment);
    String notification =
        jdbc.queryForObject(
            "SELECT text FROM outbox WHERE idempotency_key = ?",
            String.class,
            "application:" + created.id() + ":status:1:requester");
    assertThat(notification.codePointCount(0, notification.length())).isLessThanOrEqualTo(4096);
    assertThat(notification).startsWith("Статус заявки №" + created.number());
  }

  @Test
  void commitsOnlyManagersMessagesWithoutRequesterOrDeliveryAddress() {
    for (Requester absent :
        new Requester[] {null, new Requester("LANDING", null, null, "Customer")}) {
      Application created =
          applications.create(NotificationTestData.brief(), "LANDING", absent, java.util.Map.of());
      Application changed =
          applications.transition(created.id(), ApplicationStatus.IN_REVIEW, "manager", null);
      assertThat(keys(created.id()))
          .containsExactlyInAnyOrder(
              "application:" + created.id() + ":created:managers",
              "application:" + changed.id() + ":status:1:managers");
    }
  }

  @Test
  void rollsBackCreationWhenBeforeCommitQueueWriteFails() {
    OutboxWriter writerTarget = AopTestUtils.getUltimateTargetObject(writer);
    AtomicInteger writes = new AtomicInteger();
    doAnswer(
            invocation -> {
              Object result = invocation.callRealMethod();
              if (writes.incrementAndGet() == 2) {
                throw new IllegalStateException("Queue write failed");
              }
              return result;
            })
        .when(writerTarget)
        .enqueue(anyString(), any(OutgoingMessage.class));
    long before = jdbc.queryForObject("SELECT count(*) FROM applications", Long.class);
    assertThatThrownBy(() -> applications.create(NotificationTestData.brief(), "DIALOG", requester))
        .isExactlyInstanceOf(IllegalStateException.class)
        .hasMessage("Queue write failed");
    assertThat(writes.get()).isEqualTo(2);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM applications", Long.class))
        .isEqualTo(before);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox", Long.class)).isZero();
  }

  @Test
  void rollsBackStatusHistoryAndNotificationsWhenBeforeCommitFails() {
    Application created = applications.create(NotificationTestData.brief(), "DIALOG", requester);
    OutboxWriter writerTarget = AopTestUtils.getUltimateTargetObject(writer);
    doAnswer(
            invocation -> {
              invocation.callRealMethod();
              throw new IllegalStateException("Queue write failed");
            })
        .when(writerTarget)
        .enqueue(anyString(), any(OutgoingMessage.class));
    assertThatThrownBy(() ->
            applications.transition(
                created.id(), ApplicationStatus.IN_REVIEW, "manager", "comment"))
        .isExactlyInstanceOf(IllegalStateException.class)
        .hasMessage("Queue write failed");
    assertThat(applications.findById(created.id()).orElseThrow().status())
        .isEqualTo(ApplicationStatus.NEW);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM application_status_history WHERE application_id = ?",
                Integer.class,
                created.id()))
        .isZero();
    assertThat(keys(created.id())).hasSize(2);
  }

  @Test
  void outerRollbackDoesNotCommitApplicationOrQueueEntries() {
    UUID[] id = new UUID[1];
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(status -> {
          id[0] = applications.create(NotificationTestData.brief(), "DIALOG", requester).id();
          status.setRollbackOnly();
        });
    assertThat(applications.findById(id[0])).isEmpty();
    assertThat(keys(id[0])).isEmpty();
  }

  @Test
  void rejectsQueueWriteWithoutBusinessTransaction() {
    assertThatThrownBy(() ->
            outbox.enqueue(
                "APPLICATION_CREATED",
                new OutgoingMessage(
                    new ru.yandex.masterbot.domain.channel.Target(
                        ru.yandex.masterbot.domain.channel.Channel.TELEGRAM, "chat"),
                    "text",
                    List.of(),
                    "outside-tx")))
        .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
  }

  private List<String> keys(UUID id) {
    return jdbc.queryForList(
        "SELECT idempotency_key FROM outbox WHERE idempotency_key LIKE ?",
        String.class,
        "application:" + id + ":%");
  }
}
