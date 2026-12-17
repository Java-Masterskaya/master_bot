package ru.yandex.masterbot.config;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.webhook.TelegramDeliveryLifecycle;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth;
import ru.yandex.masterbot.application.channel.ChannelPollingLifecycle;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.channels.telegram", name = "enabled", havingValue = "true")
public class TelegramDeliveryConfig {
  @Bean
  public TelegramDeliveryLifecycle telegramDeliveryLifecycle(
      TelegramClient client,
      ObjectProvider<TelegramWebhookProperties> webhook,
      @Qualifier("telegramPollingLifecycle") ObjectProvider<ChannelPollingLifecycle> polling,
      ChannelPollingHealth health) {
    return new TelegramDeliveryLifecycle(
        client, webhook.getIfAvailable(), polling.getIfAvailable(), health);
  }
}
