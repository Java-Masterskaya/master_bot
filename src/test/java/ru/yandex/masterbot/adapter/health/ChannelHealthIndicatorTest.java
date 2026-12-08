package ru.yandex.masterbot.adapter.health;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.Status;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.channel.Channel;

class ChannelHealthIndicatorTest {

  private ChannelPollingHealth pollingHealth;
  private AppProperties appProperties;
  private ChannelHealthIndicator healthIndicator;

  @BeforeEach
  void setUp() {
    pollingHealth = mock(ChannelPollingHealth.class);

    AppProperties.Channel telegram = pollingChannel();
    AppProperties.Channel yandex360 = pollingChannel();

    // Для теста не нужны остальные настройки приложения.
    // Они не участвуют в работе ChannelHealthIndicator.
    appProperties =
        new AppProperties(
            null,
            null,
            null,
            null,
            new AppProperties.Channels(telegram, yandex360),
            null,
            null,
            null);

    healthIndicator = new ChannelHealthIndicator(pollingHealth, appProperties);
  }

  @Test
  void shouldReflectPollingStatusTransitions() {
    Instant successfulPollTime = Instant.parse("2026-12-08T10:00:00Z");

    // 1. Экземпляр запущен, но ожидает освобождения advisory lock.
    mockSnapshots(
        snapshot(true, false, true, null, null, null),
        snapshot(true, true, false, successfulPollTime, null, null));

    Health standbyHealth = healthIndicator.health();

    assertThat(standbyHealth.getStatus()).isEqualTo(Status.UP);
    assertChannelStatus(standbyHealth, Channel.TELEGRAM, "STANDBY", "UP");

    // 2. Lock получен, но успешного опроса ещё не было.
    // Второй включённый канал имеет UP, но UNKNOWN первого канала
    // переводит общий статус в UNKNOWN.
    mockSnapshots(
        snapshot(true, true, false, null, null, null),
        snapshot(true, true, false, successfulPollTime, null, null));

    Health initialHealth = healthIndicator.health();

    assertThat(initialHealth.getStatus()).isEqualTo(Status.UNKNOWN);
    assertChannelStatus(initialHealth, Channel.TELEGRAM, "ACTIVE", "UNKNOWN");

    // 3. Первый опрос успешно завершился.
    mockSnapshots(
        snapshot(true, true, false, successfulPollTime, null, null),
        snapshot(true, true, false, successfulPollTime, null, null));

    Health activeHealth = healthIndicator.health();

    assertThat(activeHealth.getStatus()).isEqualTo(Status.UP);
    assertChannelStatus(activeHealth, Channel.TELEGRAM, "ACTIVE", "UP");

    // 4. Во время опроса произошла ошибка.
    Instant errorTime = Instant.parse("2026-12-08T10:01:00Z");
    mockSnapshots(
        snapshot(true, true, false, successfulPollTime, errorTime, "Polling failed"),
        snapshot(true, true, false, successfulPollTime, null, null));

    Health failedHealth = healthIndicator.health();

    assertThat(failedHealth.getStatus()).isEqualTo(Status.DOWN);
    assertChannelStatus(failedHealth, Channel.TELEGRAM, "ACTIVE", "DOWN");

    // 5. Следующий успешный опрос сбрасывает ошибку.
    mockSnapshots(
        snapshot(true, true, false, errorTime, null, null),
        snapshot(true, true, false, successfulPollTime, null, null));

    Health recoveredHealth = healthIndicator.health();

    assertThat(recoveredHealth.getStatus()).isEqualTo(Status.UP);
    assertChannelStatus(recoveredHealth, Channel.TELEGRAM, "ACTIVE", "UP");

    // 6. Polling-поток остановился.
    mockSnapshots(
        snapshot(false, false, false, errorTime, null, null),
        snapshot(true, true, false, successfulPollTime, null, null));

    Health stoppedHealth = healthIndicator.health();

    assertThat(stoppedHealth.getStatus()).isEqualTo(Status.DOWN);
    assertChannelStatus(stoppedHealth, Channel.TELEGRAM, "ACTIVE", "DOWN");
  }

  @Test
  void shouldReturnDownWhenAtLeastOneActiveChannelIsDown() {
    // Telegram имеет UNKNOWN, Yandex 360 имеет DOWN.
    // DOWN имеет приоритет над UNKNOWN.
    mockSnapshots(
        snapshot(true, true, false, null, null, null),
        snapshot(false, false, false, null, null, null));

    Health health = healthIndicator.health();

    assertThat(health.getStatus()).isEqualTo(Status.DOWN);
    assertChannelStatus(health, Channel.TELEGRAM, "ACTIVE", "UNKNOWN");
    assertChannelStatus(health, Channel.YANDEX360, "ACTIVE", "DOWN");
  }

  @Test
  void shouldReturnUnknownWhenAtLeastOnePollingChannelIsUnknown() {
    mockSnapshots(
        snapshot(true, true, false, Instant.now(), null, null),
        snapshot(true, true, false, null, null, null));

    Health health = healthIndicator.health();

    assertThat(health.getStatus()).isEqualTo(Status.UNKNOWN);
    assertChannelStatus(health, Channel.TELEGRAM, "ACTIVE", "UP");
    assertChannelStatus(health, Channel.YANDEX360, "ACTIVE", "UNKNOWN");
  }

  @Test
  void shouldReturnUnknownWhenAllPollingChannelsAreUnknown() {
    mockSnapshots(
        snapshot(true, true, false, null, null, null),
        snapshot(true, true, false, null, null, null));

    Health health = healthIndicator.health();

    assertThat(health.getStatus()).isEqualTo(Status.UNKNOWN);
    assertChannelStatus(health, Channel.TELEGRAM, "ACTIVE", "UNKNOWN");
    assertChannelStatus(health, Channel.YANDEX360, "ACTIVE", "UNKNOWN");
  }

  @Test
  void shouldReturnUpWhenOneChannelIsActiveAndAnotherIsWaitingForLock() {
    mockSnapshots(
        snapshot(true, true, false, Instant.now(), null, null),
        snapshot(true, false, true, null, null, null));

    Health health = healthIndicator.health();

    assertThat(health.getStatus()).isEqualTo(Status.UP);
    assertChannelStatus(health, Channel.TELEGRAM, "ACTIVE", "UP");
    assertChannelStatus(health, Channel.YANDEX360, "STANDBY", "UP");
  }

  @Test
  void shouldIgnoreDisabledChannelWhenCalculatingOverallHealth() {
    AppProperties.Channel telegram = pollingChannel();
    AppProperties.Channel disabledYandex =
        new AppProperties.Channel(false, "http://localhost", "token", AppProperties.Mode.POLLING);

    appProperties =
        new AppProperties(
            null,
            null,
            null,
            null,
            new AppProperties.Channels(telegram, disabledYandex),
            null,
            null,
            null);

    healthIndicator = new ChannelHealthIndicator(pollingHealth, appProperties);

    mockSnapshots(
        snapshot(true, true, false, Instant.now(), null, null),
        snapshot(false, false, false, null, null, null));

    Health health = healthIndicator.health();

    assertThat(health.getStatus()).isEqualTo(Status.UP);
    assertChannelStatus(health, Channel.TELEGRAM, "ACTIVE", "UP");
    assertChannelStatus(health, Channel.YANDEX360, "DISABLED", "UNKNOWN");
  }

  @Test
  void shouldIgnoreWebhookUnknownWhenCalculatingOverallHealth() {
    AppProperties.Channel telegram = pollingChannel();
    AppProperties.Channel yandexWebhook =
        new AppProperties.Channel(true, "http://localhost", "token", AppProperties.Mode.WEBHOOK);

    appProperties =
        new AppProperties(
            null,
            null,
            null,
            null,
            new AppProperties.Channels(telegram, yandexWebhook),
            null,
            null,
            null);

    healthIndicator = new ChannelHealthIndicator(pollingHealth, appProperties);

    mockSnapshots(
        snapshot(true, true, false, Instant.now(), null, null),
        snapshot(false, false, false, null, null, null));

    Health health = healthIndicator.health();

    // Telegram UP, Yandex 360 WEBHOOK / UNKNOWN.
    // Webhook не участвует в расчёте общего статуса.
    assertThat(health.getStatus()).isEqualTo(Status.UP);
    assertChannelStatus(health, Channel.TELEGRAM, "ACTIVE", "UP");
    assertChannelStatus(health, Channel.YANDEX360, "WEBHOOK", "UNKNOWN");
  }

  @Test
  void shouldReturnUnknownWhenAllEnabledChannelsUseWebhook() {
    AppProperties.Channel telegramWebhook =
        new AppProperties.Channel(true, "http://localhost", "token", AppProperties.Mode.WEBHOOK);
    AppProperties.Channel yandexWebhook =
        new AppProperties.Channel(true, "http://localhost", "token", AppProperties.Mode.WEBHOOK);

    appProperties =
        new AppProperties(
            null,
            null,
            null,
            null,
            new AppProperties.Channels(telegramWebhook, yandexWebhook),
            null,
            null,
            null);

    healthIndicator = new ChannelHealthIndicator(pollingHealth, appProperties);

    mockSnapshots(
        snapshot(false, false, false, null, null, null),
        snapshot(false, false, false, null, null, null));

    Health health = healthIndicator.health();

    // Нет ни одного учитываемого polling-канала.
    assertThat(health.getStatus()).isEqualTo(Status.UNKNOWN);
    assertChannelStatus(health, Channel.TELEGRAM, "WEBHOOK", "UNKNOWN");
    assertChannelStatus(health, Channel.YANDEX360, "WEBHOOK", "UNKNOWN");
  }

  @Test
  void shouldReturnUnknownWhenAllChannelsAreDisabled() {
    AppProperties.Channel disabledTelegram =
        new AppProperties.Channel(false, "http://localhost", "token", AppProperties.Mode.POLLING);
    AppProperties.Channel disabledYandex =
        new AppProperties.Channel(false, "http://localhost", "token", AppProperties.Mode.POLLING);

    appProperties =
        new AppProperties(
            null,
            null,
            null,
            null,
            new AppProperties.Channels(disabledTelegram, disabledYandex),
            null,
            null,
            null);

    healthIndicator = new ChannelHealthIndicator(pollingHealth, appProperties);

    mockSnapshots(
        snapshot(false, false, false, null, null, null),
        snapshot(false, false, false, null, null, null));

    Health health = healthIndicator.health();

    assertThat(health.getStatus()).isEqualTo(Status.UNKNOWN);
  }

  @Test
  void shouldReturnUnknownWhenPollingChannelSnapshotIsMissing() {
    // Yandex 360 работает в WEBHOOK и не участвует в расчёте.
    AppProperties.Channel telegram = pollingChannel();
    AppProperties.Channel yandexWebhook =
        new AppProperties.Channel(true, "http://localhost", "token", AppProperties.Mode.WEBHOOK);

    appProperties =
        new AppProperties(
            null,
            null,
            null,
            null,
            new AppProperties.Channels(telegram, yandexWebhook),
            null,
            null,
            null);

    healthIndicator = new ChannelHealthIndicator(pollingHealth, appProperties);

    when(pollingHealth.snapshot())
        .thenReturn(Map.of(Channel.YANDEX360, snapshot(false, false, false, null, null, null)));

    Health health = healthIndicator.health();

    // Включённый polling-канал отсутствует в ChannelPollingHealth.
    assertThat(health.getStatus()).isEqualTo(Status.UNKNOWN);
  }

  private void mockSnapshots(
      ChannelPollingHealth.ChannelSnapshot telegram,
      ChannelPollingHealth.ChannelSnapshot yandex360) {
    when(pollingHealth.snapshot())
        .thenReturn(
            Map.of(
                Channel.TELEGRAM, telegram,
                Channel.YANDEX360, yandex360));
  }

  private void assertChannelStatus(
      Health health, Channel channel, String expectedStatus, String expectedHealth) {
    Map<?, ?> details = channelDetails(health, channel);

    assertThat(details.get("status")).isEqualTo(expectedStatus);
    assertThat(details.get("health")).isEqualTo(expectedHealth);
  }

  private Map<?, ?> channelDetails(Health health, Channel channel) {
    Object details = health.getDetails().get(channel.name());

    assertThat(details).isInstanceOf(Map.class);

    return (Map<?, ?>) details;
  }

  private ChannelPollingHealth.ChannelSnapshot snapshot(
      boolean running,
      boolean lockAcquired,
      boolean waitingForLock,
      Instant lastSuccessfulPoll,
      Instant lastErrorAt,
      String lastError) {
    return new ChannelPollingHealth.ChannelSnapshot(
        running, lockAcquired, waitingForLock, lastSuccessfulPoll, lastErrorAt, lastError);
  }

  private AppProperties.Channel pollingChannel() {
    return new AppProperties.Channel(true, "http://localhost", "token", AppProperties.Mode.POLLING);
  }
}
