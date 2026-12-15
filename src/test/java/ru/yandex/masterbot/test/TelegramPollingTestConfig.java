package ru.yandex.masterbot.test;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.yandex.masterbot.adapter.telegram.TelegramUpdateSource;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.inbound.TelegramUpdateProcessor;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.channels.telegram", name = "enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "app.channels.telegram", name = "mode", havingValue = "polling")
public class TelegramPollingTestConfig {

  @Bean
  public TelegramUpdateSource telegramUpdateSource(
      TelegramClient client, TelegramUpdateProcessor processor) {
    return new TelegramUpdateSource(client, processor);
  }
}
