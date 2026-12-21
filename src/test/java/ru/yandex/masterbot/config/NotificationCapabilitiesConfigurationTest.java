package ru.yandex.masterbot.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import ru.yandex.masterbot.adapter.telegram.outbound.TelegramMessengerCapabilities;
import ru.yandex.masterbot.adapter.yandex360.outbound.YandexMessengerCapabilities;
import ru.yandex.masterbot.application.channel.ChannelCapabilities;
import ru.yandex.masterbot.application.channel.ChannelRegistry;
import ru.yandex.masterbot.application.channel.exception.ChannelNotAvailableException;
import ru.yandex.masterbot.domain.channel.Channel;

class NotificationCapabilitiesConfigurationTest {
  @Test
  void preparesTextWithExistingCapabilitiesWhileTransportRemainsDisabled() {
    new ApplicationContextRunner()
        .withUserConfiguration(MessengerConfiguration.class)
        .run(context -> {
          assertThat(context).hasNotFailed();
          ChannelCapabilities capabilities = context.getBean(ChannelCapabilities.class);
          assertThat(capabilities.capabilities(Channel.TELEGRAM))
              .isInstanceOf(TelegramMessengerCapabilities.class);
          assertThat(capabilities.capabilities(Channel.YANDEX360))
              .isInstanceOf(YandexMessengerCapabilities.class);
          assertThat(capabilities.capabilities(Channel.TELEGRAM).maxTextLength()).isEqualTo(4096);
          assertThat(capabilities.capabilities(Channel.YANDEX360).maxTextLength()).isEqualTo(6000);
          AppProperties properties = mock(AppProperties.class);
          AppProperties.Channel disabled =
              new AppProperties.Channel(false, null, null, AppProperties.Mode.POLLING);
          when(properties.channels()).thenReturn(new AppProperties.Channels(disabled, disabled));
          ChannelRegistry transports = new ChannelRegistry(List.of(), properties);
          for (Channel channel : Channel.values()) {
            assertThat(transports.contains(channel)).isFalse();
            assertThatThrownBy(() -> transports.sender(channel))
                .isInstanceOf(ChannelNotAvailableException.class);
          }
        });
  }
}
