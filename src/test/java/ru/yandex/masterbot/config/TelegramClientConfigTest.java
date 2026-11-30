package ru.yandex.masterbot.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;

class TelegramClientConfigTest {
  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withUserConfiguration(PropertiesConfiguration.class, TelegramClientConfig.class)
          .withBean(ObjectMapper.class, ObjectMapper::new)
          .withPropertyValues(
              "app.db.url=jdbc:test",
              "app.db.username=user",
              "app.db.password=password",
              "app.admin.token=admin",
              "app.intake.token=intake",
              "app.nats.url=nats://localhost:4222",
              "app.channels.telegram.enabled=false",
              "app.channels.yandex360.enabled=false",
              "app.managers-chat.channel=telegram",
              "app.evaluation.enabled=false");

  @Test
  void doesNotCreateClientForDisabledChannel() {
    runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(TelegramClient.class));
  }

  @Test
  void createsClientWithoutCallingTelegram() {
    runner
        .withPropertyValues(
            "app.channels.telegram.enabled=true",
            "app.channels.telegram.token=test",
            "app.channels.telegram.base-url=https://api.telegram.org")
        .run(context -> assertThat(context).hasNotFailed().hasSingleBean(TelegramClient.class));
  }

  @Test
  void rejectsEnabledChannelWithoutToken() {
    runner
        .withPropertyValues(
            "app.channels.telegram.enabled=true",
            "app.channels.telegram.base-url=https://api.telegram.org")
        .run(context -> assertThat(context).hasFailed());
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(AppProperties.class)
  static class PropertiesConfiguration {}
}
