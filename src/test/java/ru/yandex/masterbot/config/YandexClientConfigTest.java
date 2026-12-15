package ru.yandex.masterbot.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import ru.yandex.masterbot.adapter.yandex360.client.YandexClient;
import ru.yandex.masterbot.adapter.yandex360.inbound.YandexUpdateSource;
import ru.yandex.masterbot.domain.channel.Channel;

class YandexClientConfigTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withUserConfiguration(
              PropertiesConfiguration.class, YandexClientConfig.class, YandexClient.class)
          .withBean(RestClient.Builder.class, RestClient::builder)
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

              // Channels
              "app.channels.telegram.enabled=false",
              "app.channels.yandex360.enabled=false",

              // Polling
              "app.polling.initial-backoff=1s",
              "app.polling.max-backoff=30s",
              "app.polling.idle-delay=250ms",
              "app.polling.stop-timeout=10s",
              "app.polling.backoff-jitter=0.2",

              // Managers chat
              "app.managers-chat.channel=yandex360",
              "app.managers-chat.chat-id=test-chat",

              // Evaluation
              "app.evaluation.enabled=false");

  @Test
  void doesNotCreateClientForDisabledChannel() {
    runner.run(context -> {
      assertThat(context).hasNotFailed();
      assertThat(context).doesNotHaveBean(YandexClient.class);
      assertThat(context).doesNotHaveBean("yandexRestClient");
    });
  }

  @Test
  void createsClientForEnabledChannel() {
    runner
        .withPropertyValues(
            "app.channels.yandex360.enabled=true",
            "app.channels.yandex360.token=test-token",
            "app.channels.yandex360.base-url=https://api.example.test",
            "app.channels.yandex360.mode=WEBHOOK")
        .run(context -> {
          assertThat(context).hasNotFailed();
          assertThat(context).hasSingleBean(YandexClient.class);
          assertThat(context).hasBean("yandexRestClient");
        });
  }

  @Test
  void rejectsEnabledChannelWithoutToken() {
    runner
        .withPropertyValues(
            "app.channels.yandex360.enabled=true",
            "app.channels.yandex360.base-url=https://api.example.test")
        .run(context ->
            assertThat(context)
                .hasFailed()
                .getFailure()
                .hasStackTraceContaining("app.channels.yandex360.token is required"));
  }

  @Test
  void rejectsEnabledChannelWithoutBaseUrl() {
    runner
        .withPropertyValues(
            "app.channels.yandex360.enabled=true", "app.channels.yandex360.token=test-token")
        .run(context ->
            assertThat(context)
                .hasFailed()
                .getFailure()
                .hasStackTraceContaining("app.channels.yandex360.base-url is required"));
  }

  @Test
  void startsContextWithEnabledYandexChannel() {
    runner
        .withPropertyValues(
            "app.channels.yandex360.enabled=true",
            "app.channels.yandex360.token=test-token",
            "app.channels.yandex360.base-url=https://api.example.test",
            "app.channels.yandex360.mode=WEBHOOK")
        .withUserConfiguration(YandexUpdateSource.class)
        .run(context -> {
          assertThat(context).hasNotFailed();
          assertThat(context).hasSingleBean(YandexClient.class);
          assertThat(context).hasBean("yandexRestClient");
          assertThat(context).hasSingleBean(YandexUpdateSource.class);

          assertThat(context.getBean(YandexUpdateSource.class).channel())
              .isEqualTo(Channel.YANDEX360);
        });
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(AppProperties.class)
  static class PropertiesConfiguration {}
}
