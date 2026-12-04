package ru.yandex.masterbot.config.channel;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.yandex.masterbot.adapter.telegram.TelegramUpdateSource;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.yandex360.YandexUpdateSource;
import ru.yandex.masterbot.adapter.yandex360.client.YandexClient;
import ru.yandex.masterbot.port.UpdateSource;

@Configuration
public class ChannelConfiguration {

  @Bean
  @ConditionalOnProperty(prefix = "app.channels.telegram", name = "enabled", havingValue = "true")
  public UpdateSource telegramUpdateSource(TelegramClient telegramClient) {
    return new TelegramUpdateSource(telegramClient);
  }

  @Bean
  @ConditionalOnProperty(prefix = "app.channels.yandex360", name = "enabled", havingValue = "true")
  public UpdateSource yandex360UpdateSource(YandexClient yandex360Client) {
    return new YandexUpdateSource(yandex360Client);
  }
}
