package ru.yandex.masterbot.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.yandex.masterbot.application.channel.ChannelRegistry;
import ru.yandex.masterbot.application.outbox.OutboxHandler;
import ru.yandex.masterbot.application.outbox.OutboxMessageHandler;

/** Подключает доставку сообщений диалога и уведомлений через реестр каналов. */
@Configuration(proxyBeanMethods = false)
public class OutboxConfiguration {

  @Bean
  public OutboxHandler dialogMessageHandler(ChannelRegistry registry, ObjectMapper mapper) {
    return new OutboxMessageHandler("DIALOG_MESSAGE", registry, mapper);
  }

  @Bean
  public OutboxHandler applicationCreatedHandler(ChannelRegistry registry, ObjectMapper mapper) {
    return new OutboxMessageHandler("APPLICATION_CREATED", registry, mapper);
  }

  @Bean
  public OutboxHandler applicationStatusChangedHandler(
      ChannelRegistry registry, ObjectMapper mapper) {
    return new OutboxMessageHandler("APPLICATION_STATUS_CHANGED", registry, mapper);
  }

  @Bean
  public OutboxHandler evaluationCompletedHandler(ChannelRegistry registry, ObjectMapper mapper) {
    return new OutboxMessageHandler("EVALUATION_COMPLETED", registry, mapper);
  }
}
