package ru.yandex.masterbot.adapter.telegram.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import ru.yandex.masterbot.adapter.telegram.client.TelegramApiException;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth;
import ru.yandex.masterbot.application.channel.ChannelPollingLifecycle;
import ru.yandex.masterbot.config.TelegramWebhookProperties;
import ru.yandex.masterbot.domain.channel.Channel;

class TelegramDeliveryLifecycleTest {
  @Test
  void startsPollingOnceWithoutCallingTelegramClient() {
    TelegramClient client = mock(TelegramClient.class);
    ChannelPollingLifecycle polling = mock(ChannelPollingLifecycle.class);
    TelegramDeliveryLifecycle delivery =
        new TelegramDeliveryLifecycle(client, null, polling, new ChannelPollingHealth());

    delivery.start();
    delivery.start();

    verify(polling).start();
    assertThat(delivery.isReady()).isTrue();
    delivery.stop();
    verify(polling).stop();
    verifyNoInteractions(client);
  }

  @Test
  void serializesPollingStopWithConcurrentRestart() throws Exception {
    TelegramClient client = mock(TelegramClient.class);
    ChannelPollingLifecycle polling = mock(ChannelPollingLifecycle.class);
    TelegramDeliveryLifecycle delivery =
        new TelegramDeliveryLifecycle(client, null, polling, new ChannelPollingHealth());
    AtomicBoolean pollingRunning = new AtomicBoolean();
    CountDownLatch stopEntered = new CountDownLatch(1);
    CountDownLatch finishStop = new CountDownLatch(1);
    doAnswer(
            invocation -> {
              pollingRunning.set(true);
              return null;
            })
        .when(polling)
        .start();
    doAnswer(
            invocation -> {
              stopEntered.countDown();
              assertThat(finishStop.await(2, TimeUnit.SECONDS)).isTrue();
              pollingRunning.set(false);
              return null;
            })
        .when(polling)
        .stop();
    FutureTask<Void> stopTask = new FutureTask<>(delivery::stop, null);
    FutureTask<Void> startTask = new FutureTask<>(delivery::start, null);
    Thread stopThread = Thread.ofPlatform().unstarted(stopTask);
    Thread startThread = Thread.ofPlatform().unstarted(startTask);

    delivery.start();
    try {
      stopThread.start();
      assertThat(stopEntered.await(2, TimeUnit.SECONDS)).isTrue();
      assertThat(delivery.isReady()).isFalse();
      assertThat(delivery.isRunning()).isFalse();
      startThread.start();
      await()
          .atMost(Duration.ofSeconds(2))
          .until(() -> startThread.getState() == Thread.State.BLOCKED || startTask.isDone());
      assertThat(startThread.getState()).isEqualTo(Thread.State.BLOCKED);
      assertThat(delivery.isRunning()).isFalse();
      assertThat(delivery.isReady()).isFalse();
      finishStop.countDown();
      stopTask.get(2, TimeUnit.SECONDS);
      startTask.get(2, TimeUnit.SECONDS);

      assertThat(pollingRunning.get()).isTrue();
      assertThat(delivery.isReady()).isTrue();
      assertThat(delivery.isRunning()).isTrue();
      verify(polling, times(2)).start();
      verify(polling).stop();
      verifyNoInteractions(client);
    } finally {
      finishStop.countDown();
      stopThread.join(2000);
      startThread.join(2000);
    }
  }

  @Test
  void isolatesPollingStartupFailure() {
    TelegramClient client = mock(TelegramClient.class);
    ChannelPollingLifecycle polling = mock(ChannelPollingLifecycle.class);
    ChannelPollingHealth health = new ChannelPollingHealth();
    doThrow(new IllegalStateException("secret")).when(polling).start();
    TelegramDeliveryLifecycle delivery =
        new TelegramDeliveryLifecycle(client, null, polling, health);

    delivery.start();
    delivery.start();

    assertThat(delivery.isReady()).isFalse();
    assertThat(health.snapshot(Channel.TELEGRAM).lastError()).doesNotContain("secret");
    verify(polling).start();
    verifyNoInteractions(client);
  }

  @Test
  void registersWebhookOnceAndKeepsItOnShutdown() {
    TelegramClient client = mock(TelegramClient.class);
    TelegramWebhookProperties properties =
        new TelegramWebhookProperties("https://example.org/hook", "secret");
    TelegramDeliveryLifecycle delivery =
        new TelegramDeliveryLifecycle(client, properties, null, new ChannelPollingHealth());

    delivery.start();
    await().atMost(Duration.ofSeconds(2)).until(delivery::isReady);
    assertThat(delivery.isReady()).isTrue();
    delivery.stop();
    assertThat(delivery.isReady()).isFalse();
    verify(client).setWebhook(properties.url(), properties.secretToken());
    verifyNoMoreInteractions(client);
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  void keepsWebhookUnavailableOnSetupFailure(CapturedOutput output) throws Exception {
    TelegramClient client = mock(TelegramClient.class);
    doThrow(new IllegalStateException("private-webhook-secret"))
        .when(client)
        .setWebhook(anyString(), anyString());
    TelegramDeliveryLifecycle delivery =
        new TelegramDeliveryLifecycle(
            client,
            new TelegramWebhookProperties("https://example.org", "secret"),
            null,
            new ChannelPollingHealth());
    delivery.start();
    verify(client, timeout(2000)).setWebhook(anyString(), anyString());
    CountDownLatch stopped = new CountDownLatch(1);
    delivery.stop(stopped::countDown);
    assertThat(stopped.await(2, TimeUnit.SECONDS)).isTrue();
    assertThat(delivery.isReady()).isFalse();
    assertThat(output.getAll()).doesNotContain("private-webhook-secret");
    verify(client).setWebhook(anyString(), anyString());
  }

  @Test
  void retriesWithCappedBackoffAndStopsAfterSuccess() {
    TelegramClient client = mock(TelegramClient.class);
    AtomicInteger calls = new AtomicInteger();
    doAnswer(
            invocation -> {
              if (calls.incrementAndGet() <= 8) {
                throw failure(TelegramApiException.Kind.TRANSPORT, null, null, null);
              }
              return null;
            })
        .when(client)
        .setWebhook(anyString(), anyString());
    TelegramDeliveryLifecycle delivery = spy(webhookDelivery(client));
    List<Duration> delays = new ArrayList<>();
    doAnswer(
            invocation -> {
              delays.add(invocation.getArgument(0));
              return null;
            })
        .when(delivery)
        .awaitRetry(any());

    delivery.start();
    delivery.start();
    await().atMost(Duration.ofSeconds(2)).until(delivery::isReady);
    delivery.stop();

    assertThat(delays).hasSize(8);
    long[] bases = {1000, 2000, 4000, 8000, 16000, 30000, 30000, 30000};
    for (int index = 0; index < bases.length; index++) {
      assertThat(delays.get(index).toMillis())
          .isBetween(Math.round(bases[index] * 0.8), Math.round(bases[index] * 1.2));
    }
    verify(client, times(9)).setWebhook(anyString(), anyString());
    assertThat(delivery.isReady()).isFalse();
  }

  @ParameterizedTest
  @CsvSource({"400,400", "401,401", "403,403", "200,400"})
  void stopsOnPermanentApiFailure(int status, int code) throws Exception {
    TelegramClient client = mock(TelegramClient.class);
    doThrow(failure(TelegramApiException.Kind.API, status, code, null))
        .when(client)
        .setWebhook(anyString(), anyString());
    TelegramDeliveryLifecycle delivery = spy(webhookDelivery(client));
    CountDownLatch stopped = new CountDownLatch(1);
    delivery.start();
    verify(client, timeout(2000)).setWebhook(anyString(), anyString());
    delivery.stop(stopped::countDown);
    assertThat(stopped.await(2, TimeUnit.SECONDS)).isTrue();
    verify(delivery, never()).awaitRetry(any());
    assertThat(delivery.isReady()).isFalse();
  }

  @ParameterizedTest
  @CsvSource({
    "API,429,429",
    "API,503,503",
    "API,200,429",
    "INVALID_RESPONSE,200,0",
    "TRANSPORT,0,0"
  })
  void retriesTemporaryFailures(String kind, int status, int code) {
    TelegramClient client = mock(TelegramClient.class);
    doThrow(failure(TelegramApiException.Kind.valueOf(kind), status, code, 120))
        .doNothing()
        .when(client)
        .setWebhook(anyString(), anyString());
    TelegramDeliveryLifecycle delivery = spy(webhookDelivery(client));
    doAnswer(
            invocation -> {
              Duration delay = invocation.getArgument(0);
              assertThat(delay.toMillis()).isBetween(120000L, 120200L);
              return null;
            })
        .when(delivery)
        .awaitRetry(any());
    delivery.start();
    await().atMost(Duration.ofSeconds(2)).until(delivery::isReady);
    delivery.stop();
    verify(client, times(2)).setWebhook(anyString(), anyString());
  }

  @Test
  void wakesRetryWaitOnStop() throws Exception {
    TelegramClient client = mock(TelegramClient.class);
    doThrow(failure(TelegramApiException.Kind.API, 429, 429, 3600))
        .when(client)
        .setWebhook(anyString(), anyString());
    TelegramDeliveryLifecycle delivery = spy(webhookDelivery(client));
    delivery.start();
    verify(delivery, timeout(2000)).awaitRetry(any());
    CountDownLatch stopped = new CountDownLatch(1);
    delivery.stop(stopped::countDown);
    assertThat(stopped.await(2, TimeUnit.SECONDS)).isTrue();
    verify(client).setWebhook(anyString(), anyString());
    assertThat(delivery.isReady()).isFalse();
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void doesNotBlockOtherChannelsOrBecomeReadyAfterStop(boolean succeeds) throws Exception {
    TelegramClient client = mock(TelegramClient.class);
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch stopped = new CountDownLatch(1);
    doAnswer(
            invocation -> {
              entered.countDown();
              assertThat(release.await(2, TimeUnit.SECONDS)).isTrue();
              if (!succeeds) {
                throw failure(TelegramApiException.Kind.TRANSPORT, null, null, null);
              }
              return null;
            })
        .when(client)
        .setWebhook(anyString(), anyString());
    TelegramDeliveryLifecycle delivery = webhookDelivery(client);
    try {
      delivery.start();
      assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
      assertThat(delivery.isReady()).isFalse();
      ChannelPollingLifecycle polling = mock(ChannelPollingLifecycle.class);
      TelegramDeliveryLifecycle other =
          new TelegramDeliveryLifecycle(client, null, polling, new ChannelPollingHealth());
      other.start();
      verify(polling).start();
      other.stop();
      delivery.stop(stopped::countDown);
      assertThat(stopped.getCount()).isEqualTo(1);
      assertThatThrownBy(delivery::start).isInstanceOf(IllegalStateException.class);
      release.countDown();
      assertThat(stopped.await(2, TimeUnit.SECONDS)).isTrue();
      assertThat(delivery.isReady()).isFalse();
      verify(client).setWebhook(anyString(), anyString());
    } finally {
      release.countDown();
      delivery.stop();
    }
  }

  @Test
  void ignoresNonPositiveRetryAfter() {
    assertThat(TelegramDeliveryLifecycle.retryDelay(Duration.ofSeconds(1), -1).toMillis())
        .isBetween(800L, 1200L);
  }

  private TelegramDeliveryLifecycle webhookDelivery(TelegramClient client) {
    return new TelegramDeliveryLifecycle(
        client,
        new TelegramWebhookProperties("https://example.org/hook", "secret"),
        null,
        new ChannelPollingHealth());
  }

  private TelegramApiException failure(
      TelegramApiException.Kind kind, Integer status, Integer code, Integer retryAfter) {
    return new TelegramApiException(kind, status, code, "secret", retryAfter);
  }
}
