package ru.yandex.masterbot.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class AppPropertiesTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withUserConfiguration(PropertiesConfiguration.class)
          .withPropertyValues(
              // Database
              "app.db.url=jdbc:test",
              "app.db.username=user",
              "app.db.password=db-secret",

              // Application tokens
              "app.admin.token=admin-secret",
              "app.intake.token=intake-secret",

              // NATS
              "app.nats.url=nats://localhost:4222",

              // Channels are disabled by default.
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
  void enabledChannelsRequireTheirOwnToken() {
    for (String channel : new String[] {"telegram", "yandex360"}) {
      runner
          .withPropertyValues(
              "app.channels." + channel + ".enabled=true",
              "app.channels." + channel + ".base-url=https://example.com")
          .run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                .hasStackTraceContaining("app.channels." + channel + ".token is required");
          });
    }
  }

  @Test
  void configuredSecretsAreMasked() {
    runner
        .withPropertyValues(
            // Telegram enabled with complete configuration.
            "app.channels.telegram.enabled=true",
            "app.channels.telegram.token=telegram-secret",
            "app.channels.telegram.mode=polling",
            "app.channels.telegram.base-url=https://api.telegram.org",

            // Yandex360 disabled, but its token must also be masked.
            "app.channels.yandex360.enabled=false",
            "app.channels.yandex360.token=yandex-secret")
        .run(context -> {
          assertThat(context).hasNotFailed();

          String value = context.getBean(AppProperties.class).toString();

          assertThat(value)
              .doesNotContain(
                  "db-secret", "admin-secret", "intake-secret", "telegram-secret", "yandex-secret");
        });
  }

  @Test
  void enabledChannelsRequireTheirOwnBaseUrl() {
    for (String channel : new String[] {"telegram", "yandex360"}) {
      runner
          .withPropertyValues(
              "app.channels." + channel + ".enabled=true",
              "app.channels." + channel + ".token=test-token")
          .run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                .hasStackTraceContaining("app.channels." + channel + ".base-url is required");
          });
    }
  }

  @Test
  void addressedManagersRequireKnownChannelAtStartup() {
    for (String channel : new String[] {"unknown", "", " "}) {
      runner
          .withPropertyValues("app.managers-chat.channel=" + channel)
          .run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                .hasStackTraceContaining("app.managers-chat.channel must be known");
          });
    }
    assertThat(new AppProperties.ManagersChat(null, "test-chat").isChannelKnown()).isFalse();
  }

  @Test
  void knownManagersChannelsAndAliasAllowStartupWithDisabledTransports() {
    for (String channel :
        new String[] {"telegram", "TeLeGrAm", "YANDEX360", "yandex360", "TELEMOST", "telemOst"}) {
      runner
          .withPropertyValues("app.managers-chat.channel=" + channel)
          .run(context -> assertThat(context).hasNotFailed());
    }
  }

  @Test
  void emptyManagersChatDisablesChannelValidation() {
    for (String chatId : new String[] {"", " "}) {
      runner
          .withPropertyValues(
              "app.managers-chat.channel=unknown", "app.managers-chat.chat-id=" + chatId)
          .run(context -> assertThat(context).hasNotFailed());
    }
    assertThat(new AppProperties.ManagersChat(null, null).isChannelKnown()).isTrue();
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(AppProperties.class)
  static class PropertiesConfiguration {}
}
