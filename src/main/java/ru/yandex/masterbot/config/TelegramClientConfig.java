package ru.yandex.masterbot.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;

/** Настройки HTTP-транспорта Telegram; создание бина не обращается к сети. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.channels.telegram", name = "enabled", havingValue = "true")
public class TelegramClientConfig {
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);
  private static final Duration POLLING_READ_TIMEOUT = Duration.ofSeconds(35);

  @Bean
  public TelegramClient telegramClient(AppProperties properties, ObjectMapper mapper) {
    return new TelegramClient(
        properties.channels().telegram().baseUrl(),
        properties.channels().telegram().token(),
        mapper,
        CONNECT_TIMEOUT,
        READ_TIMEOUT,
        POLLING_READ_TIMEOUT);
  }
}
