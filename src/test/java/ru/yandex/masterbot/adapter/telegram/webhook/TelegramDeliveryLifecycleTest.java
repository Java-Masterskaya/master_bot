package ru.yandex.masterbot.adapter.telegram.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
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
    assertThat(delivery.isReady()).isTrue();
    delivery.stop();
    assertThat(delivery.isReady()).isFalse();
    verify(client).setWebhook(properties.url(), properties.secretToken());
    verifyNoMoreInteractions(client);
  }

  @Test
  void keepsWebhookUnavailableOnSetupFailure() {
    TelegramClient client = mock(TelegramClient.class);
    doThrow(new IllegalStateException()).when(client).setWebhook(anyString(), anyString());
    TelegramDeliveryLifecycle delivery =
        new TelegramDeliveryLifecycle(
            client,
            new TelegramWebhookProperties("https://example.org", "secret"),
            null,
            new ChannelPollingHealth());
    delivery.start();
    assertThat(delivery.isReady()).isFalse();
  }
}
