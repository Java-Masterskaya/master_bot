package ru.yandex.masterbot.adapter.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.inbound.TelegramUpdateProcessor;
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
      "app.nats.enabled=false"
    })
class TelegramContextSmokeTest extends AbstractIntegrationTest {
  @Autowired private ApplicationContext context;
  @Autowired private ChannelRegistry registry;
  @Autowired private TelegramUpdateSource source;

  // Мок возвращает пустые пачки: lifecycle запускается без обращений к Bot API.
  @MockitoBean(enforceOverride = true)
  private TelegramClient client;

  @Test
  void registersOneSourceProcessorAndPollingLifecycle() {
    assertThat(context.getBeansOfType(UpdateSource.class)).containsOnlyKeys("telegramUpdateSource");

    assertThat(context.getBeansOfType(TelegramUpdateProcessor.class)).hasSize(1);

    assertThat(context.getBeansOfType(ButtonPayloadStore.class)).hasSize(1);

    assertThat(context.getBeansOfType(ChannelPollingLifecycle.class))
        .containsOnlyKeys("telegramPollingLifecycle");

    assertThat(source.channel()).isEqualTo(Channel.TELEGRAM);

    ChannelAdapter adapter = registry.getRequired(Channel.TELEGRAM);

    assertThat(adapter.channel()).isEqualTo(Channel.TELEGRAM);
    assertThat(adapter.updateSource()).isSameAs(source);

    assertThat(registry.getAll())
        .extracting(ChannelAdapter::channel)
        .containsExactly(Channel.TELEGRAM);
  }
}
