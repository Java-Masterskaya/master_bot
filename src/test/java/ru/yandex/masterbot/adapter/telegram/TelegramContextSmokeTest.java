package ru.yandex.masterbot.adapter.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.inbound.TelegramUpdateProcessor;
import ru.yandex.masterbot.adapter.telegram.outbound.TelegramMessengerCapabilities;
import ru.yandex.masterbot.adapter.telegram.outbound.TelegramSendErrorClassifier;
import ru.yandex.masterbot.adapter.telegram.outbound.TelegramSender;
import ru.yandex.masterbot.application.channel.ChannelPollingLifecycle;
import ru.yandex.masterbot.application.channel.ChannelRegistry;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.port.ButtonPayloadStore;
import ru.yandex.masterbot.port.ChannelAdapter;
import ru.yandex.masterbot.port.UpdateSource;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

/** Проверяет регистрацию Telegram в полном контексте с настоящими JPA-адаптерами. */
@TestPropertySource(
    properties = {
      "app.channels.telegram.enabled=true",
      "app.channels.telegram.token=telegram-test-token",
      "app.channels.telegram.mode=polling",
      "app.channels.yandex360.enabled=false",
      "app.evaluation.enabled=false"
    })
class TelegramContextSmokeTest extends AbstractIntegrationTest {
  @Autowired private ApplicationContext context;
  @Autowired private ChannelRegistry registry;
  @Autowired private TelegramUpdateSource source;

  // Polling асинхронно удаляет webhook через mock без обращений к Bot API.
  @MockitoBean(enforceOverride = true)
  private TelegramClient client;

  @Test
  void registersTelegramComponentsAndPollingLifecycle() {
    verify(client, timeout(5000)).deleteWebhook();
    assertThat(context.getBeansOfType(UpdateSource.class)).containsOnlyKeys("telegramUpdateSource");

    assertThat(context.getBeansOfType(TelegramUpdateProcessor.class)).hasSize(1);

    assertThat(context.getBeansOfType(ButtonPayloadStore.class)).hasSize(1);

    assertThat(context.getBeansOfType(ChannelPollingLifecycle.class))
        .containsOnlyKeys("telegramPollingLifecycle");

    assertThat(source.channel()).isEqualTo(Channel.TELEGRAM);

    ChannelAdapter adapter = registry.getRequired(Channel.TELEGRAM);

    assertThat(adapter.channel()).isEqualTo(Channel.TELEGRAM);
    assertThat(adapter.updateSource()).isSameAs(source);

    assertThat(registry.sender(Channel.TELEGRAM)).isInstanceOf(TelegramSender.class);
    assertThat(registry.capabilities(Channel.TELEGRAM))
        .isInstanceOf(TelegramMessengerCapabilities.class);
    assertThat(registry.classifier(Channel.TELEGRAM))
        .isInstanceOf(TelegramSendErrorClassifier.class);

    assertThat(adapter.sender()).isSameAs(registry.sender(Channel.TELEGRAM));
    assertThat(adapter.capabilities()).isSameAs(registry.capabilities(Channel.TELEGRAM));
    assertThat(adapter.classifier()).isSameAs(registry.classifier(Channel.TELEGRAM));

    assertThat(registry.getAll())
        .extracting(ChannelAdapter::channel)
        .containsExactly(Channel.TELEGRAM);
  }
}
