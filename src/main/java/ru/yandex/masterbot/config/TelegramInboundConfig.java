package ru.yandex.masterbot.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.inbound.TelegramUpdateProcessor;
import ru.yandex.masterbot.adapter.telegram.inbound.TelegramUpdateSource;
import ru.yandex.masterbot.port.ButtonPayloadStore;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.channels.telegram", name = "enabled", havingValue = "true")
public class TelegramInboundConfig {
  @Bean
  public TelegramUpdateProcessor telegramUpdateProcessor(
      TelegramClient client, ButtonPayloadStore payloadStore) {
    return new TelegramUpdateProcessor(client, payloadStore);
  }

  @Bean
  @Conditional(PollingModeCondition.class)
  public TelegramUpdateSource telegramUpdateSource(
      TelegramClient client, TelegramUpdateProcessor processor) {
    return new TelegramUpdateSource(client, processor);
  }

  /** Использует ту же привязку enum и значение по умолчанию, что и AppProperties. */
  static class PollingModeCondition implements Condition {
    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
      return Binder.get(context.getEnvironment())
          .bind("app.channels.telegram", AppProperties.Channel.class)
          .map(channel -> channel.mode() == AppProperties.Mode.POLLING)
          .orElse(false);
    }
  }
}
