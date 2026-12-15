package ru.yandex.masterbot.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.inbound.TelegramUpdateProcessor;
import ru.yandex.masterbot.port.ButtonPayloadStore;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.channels.telegram", name = "enabled", havingValue = "true")
public class TelegramInboundConfig {
  @Bean
  public TelegramUpdateProcessor telegramUpdateProcessor(
      TelegramClient client, ButtonPayloadStore payloadStore) {
    return new TelegramUpdateProcessor(client, payloadStore);
  }
}
