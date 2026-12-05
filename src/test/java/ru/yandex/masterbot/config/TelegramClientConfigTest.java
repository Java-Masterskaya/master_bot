package ru.yandex.masterbot.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import ru.yandex.masterbot.adapter.telegram.TelegramUpdateSource;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.domain.channel.Channel;

class TelegramClientConfigTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withUserConfiguration(PropertiesConfiguration.class, TelegramClientConfig.class)
          .withBean(ObjectMapper.class, ObjectMapper::new)
          .withPropertyValues(
              // Database
              "app.db.url=jdbc:test",
              "app.db.username=user",
              "app.db.password=password",

              // Application tokens
              "app.admin.token=admin",
              "app.intake.token=intake",

              // NATS
              "app.nats.url=nats://localhost:4222",

              // Channels disabled by default
              "app.channels.telegram.enabled=false",
              "app.channels.yandex360.enabled=false",

              // Polling
              "app.polling.initial-backoff=1s",
              "app.polling.max-backoff=30s",
              "app.polling.idle-delay=250ms",
              "app.polling.stop-timeout=10s",
              "app.polling.backoff-jitter=0.2",

              // Managers chat
              "app.managers-chat.channel=telegram",
              "app.managers-chat.chat-id=test-chat",

              // Evaluation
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
        .run(context ->
            assertThat(context)
                .hasFailed()
                .getFailure()
                .hasStackTraceContaining("app.channels.telegram.token is required"));
  }

  @Test
  void startsContextWithEnabledTelegramChannel() {
    runner
        .withPropertyValues(
            "app.channels.telegram.enabled=true",
            "app.channels.telegram.token=telegram-test-token",
            "app.channels.telegram.base-url=https://api.telegram.org",
            "app.channels.telegram.mode=WEBHOOK")
        .withUserConfiguration(TelegramUpdateSource.class)
        .run(context -> {
          assertThat(context).hasNotFailed();
          assertThat(context).hasSingleBean(TelegramClient.class);
          assertThat(context).hasSingleBean(TelegramUpdateSource.class);

          assertThat(context.getBean(TelegramUpdateSource.class).channel())
              .isEqualTo(Channel.TELEGRAM);
        });
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(AppProperties.class)
  static class PropertiesConfiguration {}
}
