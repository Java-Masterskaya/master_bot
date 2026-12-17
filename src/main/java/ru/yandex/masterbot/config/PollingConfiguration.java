package ru.yandex.masterbot.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import ru.yandex.masterbot.adapter.telegram.TelegramUpdateSource;
import ru.yandex.masterbot.adapter.yandex360.inbound.YandexUpdateSource;
import ru.yandex.masterbot.application.channel.ChannelCursorStore;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth;
import ru.yandex.masterbot.application.channel.ChannelPollingLifecycle;
import ru.yandex.masterbot.application.channel.IncomingEventProcessor;
import ru.yandex.masterbot.port.ChannelLock;

@Configuration
public class PollingConfiguration {

  @Bean
  @ConditionalOnProperty(prefix = "app.channels.telegram", name = "enabled", havingValue = "true")
  @Conditional(TelegramPollingCondition.class)
  public ChannelPollingLifecycle telegramPollingLifecycle(
      TelegramUpdateSource source,
      ChannelCursorStore cursorStore,
      IncomingEventProcessor processor,
      AppProperties properties,
      ChannelLock channelLock,
      ChannelPollingHealth pollingHealth) {

    // Запуском Telegram polling управляет TelegramDeliveryLifecycle.
    return new ChannelPollingLifecycle(
        source, cursorStore, processor, properties.polling(), channelLock, pollingHealth) {
      @Override
      public boolean isAutoStartup() {
        return false;
      }
    };
  }

  @Bean
  @ConditionalOnProperty(prefix = "app.channels.yandex360", name = "enabled", havingValue = "true")
  public ChannelPollingLifecycle yandexPollingLifecycle(
      YandexUpdateSource source,
      ChannelCursorStore cursorStore,
      IncomingEventProcessor processor,
      AppProperties properties,
      ChannelLock channelLock,
      ChannelPollingHealth pollingHealth) {

    return new ChannelPollingLifecycle(
        source, cursorStore, processor, properties.polling(), channelLock, pollingHealth);
  }
}
