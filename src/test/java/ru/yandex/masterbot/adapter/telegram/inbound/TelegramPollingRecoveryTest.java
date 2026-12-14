package ru.yandex.masterbot.adapter.telegram.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import ru.yandex.masterbot.adapter.telegram.TelegramUpdateSource;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.webhook.TelegramDeliveryLifecycle;
import ru.yandex.masterbot.application.channel.ChannelCursorStore;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth;
import ru.yandex.masterbot.application.channel.ChannelPollingLifecycle;
import ru.yandex.masterbot.application.channel.IncomingEventProcessor;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.port.ChannelLock;

/** Проверяет повтор удаления webhook средствами существующего polling-цикла. */
class TelegramPollingRecoveryTest {
  @Test
  void retriesDeletionBeforeGetUpdatesAndDoesNotExposeOriginalError() {
    TelegramClient client = mock(TelegramClient.class);
    TelegramUpdateSource source =
        new TelegramUpdateSource(client, mock(TelegramUpdateProcessor.class));
    doThrow(new IllegalStateException("private-token")).doNothing().when(client).deleteWebhook();
    when(client.getUpdates(null)).thenReturn(List.of());

    assertThatThrownBy(() -> source.fetch(""))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Telegram webhook deletion failed")
        .hasNoCause()
        .hasStackTraceContaining("Telegram webhook deletion failed");
    verify(client, never()).getUpdates(any());

    source.fetch("");
    source.fetch("");

    org.mockito.InOrder order = inOrder(client);
    order.verify(client, times(2)).deleteWebhook();
    order.verify(client, times(2)).getUpdates(null);
    verifyNoMoreInteractions(client);
  }

  @Test
  void doesNotRepeatDeletionAfterGetUpdatesFailure() {
    TelegramClient client = mock(TelegramClient.class);
    TelegramUpdateSource source =
        new TelegramUpdateSource(client, mock(TelegramUpdateProcessor.class));
    when(client.getUpdates(null))
        .thenThrow(new IllegalStateException("getUpdates failed"))
        .thenReturn(List.of());

    assertThatThrownBy(() -> source.fetch("")).hasMessage("getUpdates failed");
    source.fetch("");

    org.mockito.InOrder order = inOrder(client);
    order.verify(client).deleteWebhook();
    order.verify(client, times(2)).getUpdates(null);
    verifyNoMoreInteractions(client);
  }

  @Test
  void existingPollingLoopRecoversFromDeletionFailureWithoutRestart() throws Exception {
    TelegramClient client = mock(TelegramClient.class);
    ChannelLock lock = mock(ChannelLock.class);
    ChannelCursorStore cursors = mock(ChannelCursorStore.class);
    ChannelPollingHealth health = new ChannelPollingHealth();
    TelegramUpdateSource source =
        new TelegramUpdateSource(client, mock(TelegramUpdateProcessor.class));
    ChannelPollingLifecycle polling =
        new ChannelPollingLifecycle(
            source,
            cursors,
            mock(IncomingEventProcessor.class),
            new AppProperties.Polling(
                Duration.ofMillis(10),
                Duration.ofMillis(20),
                Duration.ofMillis(10),
                Duration.ofSeconds(1),
                0.0),
            lock,
            health);
    TelegramDeliveryLifecycle delivery =
        new TelegramDeliveryLifecycle(client, null, polling, health);
    AtomicInteger deletions = new AtomicInteger();
    CountDownLatch secondDeletion = new CountDownLatch(1);
    CountDownLatch allowDeletion = new CountDownLatch(1);
    CountDownLatch fetched = new CountDownLatch(1);
    when(lock.tryAcquire(Channel.TELEGRAM)).thenReturn(true);
    when(lock.isHeld(Channel.TELEGRAM)).thenReturn(true);
    when(cursors.get(Channel.TELEGRAM)).thenReturn("");
    doAnswer(
            invocation -> {
              if (deletions.incrementAndGet() == 1) {
                throw new IllegalStateException("private-token");
              }
              secondDeletion.countDown();
              assertThat(allowDeletion.await(5, TimeUnit.SECONDS)).isTrue();
              return null;
            })
        .when(client)
        .deleteWebhook();
    when(client.getUpdates(null))
        .thenAnswer(invocation -> {
          fetched.countDown();
          return List.of();
        });

    try {
      delivery.start();
      assertThat(polling.isRunning()).isTrue();
      assertThat(secondDeletion.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(health.snapshot(Channel.TELEGRAM).lastError())
          .isEqualTo("Telegram webhook deletion failed");
      verify(client, never()).getUpdates(any());
      allowDeletion.countDown();
      assertThat(fetched.await(5, TimeUnit.SECONDS)).isTrue();
      verify(client, times(2)).deleteWebhook();
    } finally {
      allowDeletion.countDown();
      delivery.stop();
    }
  }
}
