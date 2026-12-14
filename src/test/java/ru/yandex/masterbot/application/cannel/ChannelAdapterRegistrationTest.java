package ru.yandex.masterbot.application.cannel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import ru.yandex.masterbot.adapter.telegram.TelegramChannelAdapter;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.yandex360.YandexChannelAdapter;
import ru.yandex.masterbot.config.MessengerConfiguration;
import ru.yandex.masterbot.config.TelegramOutboundConfig;
import ru.yandex.masterbot.port.ButtonPayloadStore;
import ru.yandex.masterbot.test.MessengerTestConfiguration;

class ChannelAdapterRegistrationTest {

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withUserConfiguration(
              MessengerConfiguration.class,
              MessengerTestConfiguration.class,
              TelegramOutboundConfig.class,
              TelegramChannelAdapter.class,
              YandexChannelAdapter.class)
          .withBean(TelegramClient.class, () -> mock(TelegramClient.class))
          .withBean(ButtonPayloadStore.class, () -> mock(ButtonPayloadStore.class));

  @Test
  void doesNotRegisterAdaptersWhenBothChannelsDisabled() {
    contextRunner
        .withPropertyValues(
            "app.channels.telegram.enabled=false", "app.channels.yandex360.enabled=false")
        .run(context -> {
          assertThat(context).doesNotHaveBean(TelegramChannelAdapter.class);
          assertThat(context).doesNotHaveBean(YandexChannelAdapter.class);
        });
  }

  @Test
  void registersOnlyTelegramAdapterWhenOnlyTelegramEnabled() {
    contextRunner
        .withPropertyValues(
            "app.channels.telegram.enabled=true",
            "app.channels.telegram.token=test-telegram-token",
            "app.channels.telegram.base-url=https://api.telegram.org",
            "app.channels.yandex360.enabled=false")
        .run(context -> {
          assertThat(context).hasNotFailed();
          assertThat(context).hasSingleBean(TelegramChannelAdapter.class);
          assertThat(context).doesNotHaveBean(YandexChannelAdapter.class);
        });
  }

  @Test
  void registersOnlyYandexAdapterWhenOnlyYandexEnabled() {
    contextRunner
        .withPropertyValues(
            "app.channels.telegram.enabled=false",
            "app.channels.yandex360.enabled=true",
            "app.channels.yandex360.token=test-yandex-token",
            "app.channels.yandex360.base-url=https://botapi.messenger.yandex.net/bot/v1")
        .run(context -> {
          assertThat(context).hasNotFailed();
          assertThat(context).doesNotHaveBean(TelegramChannelAdapter.class);
          assertThat(context).hasSingleBean(YandexChannelAdapter.class);
        });
  }

  @Test
  void registersBothAdaptersWhenBothChannelsEnabled() {
    contextRunner
        .withPropertyValues(
            "app.channels.telegram.enabled=true",
            "app.channels.telegram.token=test-telegram-token",
            "app.channels.telegram.base-url=https://api.telegram.org",
            "app.channels.yandex360.enabled=true",
            "app.channels.yandex360.token=test-yandex-token",
            "app.channels.yandex360.base-url=https://botapi.messenger.yandex.net/bot/v1")
        .run(context -> {
          assertThat(context).hasNotFailed();
          assertThat(context).hasSingleBean(TelegramChannelAdapter.class);
          assertThat(context).hasSingleBean(YandexChannelAdapter.class);
        });
  }
}
