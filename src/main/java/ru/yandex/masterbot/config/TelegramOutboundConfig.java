package ru.yandex.masterbot.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.outbound.TelegramMessengerCapabilities;
import ru.yandex.masterbot.adapter.telegram.outbound.TelegramRateLimiter;
import ru.yandex.masterbot.adapter.telegram.outbound.TelegramSendErrorClassifier;
import ru.yandex.masterbot.adapter.telegram.outbound.TelegramSender;
import ru.yandex.masterbot.port.ButtonPayloadStore;
import ru.yandex.masterbot.port.MessengerCapabilities;
import ru.yandex.masterbot.port.MessengerSender;
import ru.yandex.masterbot.port.SendErrorClassifier;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.channels.telegram", name = "enabled", havingValue = "true")
public class TelegramOutboundConfig {

  @Bean
  public TelegramRateLimiter telegramRateLimiter() {
    return new TelegramRateLimiter();
  }

  @Bean
  public MessengerSender telegramSender(
      TelegramClient client, TelegramRateLimiter rateLimiter, ButtonPayloadStore payloadStore) {
    return new TelegramSender(client, rateLimiter, payloadStore);
  }

  @Bean
  public SendErrorClassifier telegramSendErrorClassifier() {
    return new TelegramSendErrorClassifier();
  }

  @Bean
  public MessengerCapabilities telegramMessengerCapabilities() {
    return new TelegramMessengerCapabilities();
  }
}
