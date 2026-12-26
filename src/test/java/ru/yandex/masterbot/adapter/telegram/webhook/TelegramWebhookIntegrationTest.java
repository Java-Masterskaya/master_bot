package ru.yandex.masterbot.adapter.telegram.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import ru.yandex.masterbot.adapter.persistence.adapter.PostgresChannelLockAdapter;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.inbound.TelegramUpdateProcessor;
import ru.yandex.masterbot.application.channel.IncomingEventProcessor;
import ru.yandex.masterbot.application.dialog.DialogServiceImpl;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.port.ButtonPayloadStore;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

/** Проверяет commit, повторную доставку и сериализацию между экземплярами. */
@AutoConfigureMockMvc
@TestPropertySource(
    properties = {
      "app.channels.telegram.enabled=true",
      "app.channels.telegram.token=test",
      "app.channels.telegram.mode=webhook",
      "app.channels.yandex360.enabled=false",
      "app.channels.telegram.webhook.url=https://example.org/hook",
      "app.channels.telegram.webhook.secret-token=secret",
      "app.evaluation.enabled=false"
    })
class TelegramWebhookIntegrationTest extends AbstractIntegrationTest {
  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private DataSource dataSource;
  @Autowired private ObjectMapper mapper;
  @Autowired private TelegramDeliveryLifecycle delivery;
  @Autowired private TelegramUpdateProcessor updates;
  @Autowired private IncomingEventProcessor events;
  @Autowired private ButtonPayloadStore payloads;

  @MockitoBean(enforceOverride = true)
  private TelegramClient client;

  @MockitoSpyBean private DialogServiceImpl dialog;

  @BeforeEach
  void awaitWebhookRegistration() {
    await().atMost(Duration.ofSeconds(3)).until(delivery::isReady);
  }

  @Test
  void commitsBeforeResponseAndDeduplicatesRedelivery() throws Exception {
    String body = message(81001, 81001);
    send(body, 200);
    assertThat(
            count(
                "SELECT count(*) FROM channel_inbox WHERE update_id='81001' AND"
                    + " status='PROCESSED'"))
        .isEqualTo(1);
    int outgoing =
        count("SELECT count(*) FROM outbox WHERE idempotency_key LIKE 'dialog:telegram:81001:%'");
    assertThat(outgoing).isPositive();
    send(body, 200);
    assertThat(
            count(
                "SELECT count(*) FROM outbox WHERE idempotency_key LIKE 'dialog:telegram:81001:%'"))
        .isEqualTo(outgoing);
    verify(dialog).onEvent(any());
  }

  @Test
  void rollsBackAllEffectsAndProcessesRetry() throws Exception {
    doAnswer(
            invocation -> {
              invocation.callRealMethod();
              throw new IllegalStateException("Техническая ошибка после записи outbox");
            })
        .when(dialog)
        .onEvent(any());
    String body = message(81002, 81002);
    send(body, 503);
    assertThat(count("SELECT count(*) FROM channel_inbox WHERE update_id='81002'")).isZero();
    assertThat(
            count(
                "SELECT count(*) FROM outbox WHERE idempotency_key LIKE 'dialog:telegram:81002:%'"))
        .isZero();
    assertThat(
            count(
                "SELECT count(*) FROM dialog_states WHERE channel='TELEGRAM' AND user_id='81002'"))
        .isZero();
    doCallRealMethod().when(dialog).onEvent(any());
    send(body, 200);
    assertThat(
            count(
                "SELECT count(*) FROM channel_inbox WHERE update_id='81002' AND"
                    + " status='PROCESSED'"))
        .isEqualTo(1);
  }

  @Test
  void acknowledgesFailedInboxWithoutCallingDialog() throws Exception {
    jdbc.update(
        "INSERT INTO channel_inbox(channel, update_id, payload, status) VALUES"
            + " ('TELEGRAM','81003','{}','FAILED')");
    send(message(81003, 81003), 200);
    verifyNoInteractions(dialog);
    assertThat(
            count("SELECT count(*) FROM channel_inbox WHERE update_id='81003' AND status='FAILED'"))
        .isEqualTo(1);
  }

  @Test
  void serializesTwoInstancesUsingExistingAdvisoryLock() throws Exception {
    PostgresChannelLockAdapter firstLock = new PostgresChannelLockAdapter(dataSource);
    PostgresChannelLockAdapter secondLock = new PostgresChannelLockAdapter(dataSource);
    TelegramUpdateProcessor blockedUpdates = mock(TelegramUpdateProcessor.class);
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch finish = new CountDownLatch(1);
    when(blockedUpdates.process(any()))
        .thenAnswer(invocation -> {
          entered.countDown();
          assertThat(finish.await(5, TimeUnit.SECONDS)).isTrue();
          return java.util.Optional.empty();
        });
    TelegramWebhookController first =
        new TelegramWebhookController(firstLock, delivery, blockedUpdates, events, mapper);
    TelegramWebhookController second =
        new TelegramWebhookController(secondLock, delivery, updates, events, mapper);
    try (java.util.concurrent.ExecutorService executor = Executors.newSingleThreadExecutor()) {
      java.util.concurrent.Future<Integer> response =
          executor.submit(() ->
              first.receive(mapper.readTree("{\"update_id\":81004}")).getStatusCode().value());
      try {
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(second.receive(mapper.readTree(message(81004, 81004))).getStatusCode().value())
            .isEqualTo(503);
      } finally {
        finish.countDown();
      }
      assertThat(response.get(5, TimeUnit.SECONDS)).isEqualTo(200);
      assertThat(second.receive(mapper.readTree(message(81004, 81004))).getStatusCode().value())
          .isEqualTo(200);
    } finally {
      firstLock.release(Channel.TELEGRAM);
      secondLock.release(Channel.TELEGRAM);
    }
  }

  @Test
  void measuresTextAndCallbackLatencyWithRealDatabase() throws Exception {
    long textStarted = System.nanoTime();
    send(message(81005, 81005), 200);
    long textMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - textStarted);
    String token = payloads.save(new Target(Channel.TELEGRAM, "81005"), "continue", "v0");
    String callback =
        """
        {"update_id":81006,"callback_query":{"id":"callback-latency",
        "from":{"id":81005,"first_name":"Тест"},"message":{"message_id":1,
        "chat":{"id":81005,"type":"private"}},"data":"%s"}}
        """
            .formatted(token);
    long callbackStarted = System.nanoTime();
    send(callback, 200);
    long callbackMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - callbackStarted);
    verify(client).answerCallbackQuery("callback-latency");
    System.out.printf(
        "Webhook с PostgreSQL и mock Bot API: текст=%d мс, callback=%d мс%n",
        textMillis, callbackMillis);
  }

  private int count(String sql) {
    return jdbc.queryForObject(sql, Integer.class);
  }

  private void send(String body, int expectedStatus) throws Exception {
    mvc.perform(
            post(TelegramWebhookController.PATH)
                .header("X-Telegram-Bot-Api-Secret-Token", "secret")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().is(expectedStatus));
  }

  private String message(long updateId, long userId) {
    return """
    {"update_id":%d,"message":{"message_id":1,"from":{"id":%d,"first_name":"Тест"},
    "chat":{"id":%d,"type":"private"},"text":"/start"}}
    """
        .formatted(updateId, userId, userId);
  }
}
