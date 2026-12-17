package ru.yandex.masterbot.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class TelegramWebhookConfigTest {
  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withUserConfiguration(ScannedProperties.class)
          .withPropertyValues(
              "app.channels.yandex360.enabled=false",
              "app.channels.telegram.token=test",
              "app.channels.telegram.base-url=https://api.telegram.org",
              "app.db.url=jdbc:test",
              "app.admin.token=admin",
              "app.intake.token=intake",
              "app.nats.url=nats://localhost:4222",
              "app.managers-chat.channel=telegram",
              "app.evaluation.enabled=false",
              "app.polling.initial-backoff=1s",
              "app.polling.max-backoff=30s",
              "app.polling.idle-delay=250ms",
              "app.polling.stop-timeout=10s",
              "app.polling.backoff-jitter=0.2",
              "app.channels.telegram.enabled=true",
              "app.channels.telegram.mode=webhook",
              "app.channels.telegram.webhook.url=https://example.org/api/v1/telegram/webhook",
              "app.channels.telegram.webhook.secret-token=secret");

  @ParameterizedTest
  @CsvSource({"false,webhook,false", "true,polling,false", "true,webhook,true"})
  void requiresPropertiesOnlyForEnabledWebhookAndMasksSecrets(
      boolean enabled, String mode, boolean expected) {
    runner
        .withPropertyValues(
            "app.channels.telegram.enabled=" + enabled,
            "app.channels.telegram.mode=" + mode,
            "app.channels.telegram.webhook.url=" + (expected ? "https://example.org/hook" : ""),
            "app.channels.telegram.webhook.secret-token=" + (expected ? "secret" : ""))
        .run(context -> {
          assertThat(context).hasNotFailed();
          if (expected) {
            assertThat(context).hasSingleBean(TelegramWebhookProperties.class);
            assertThat(context.getBean(TelegramWebhookProperties.class).toString())
                .doesNotContain("=secret");
          } else {
            assertThat(context).doesNotHaveBean(TelegramWebhookProperties.class);
          }
        });
  }

  @Configuration(proxyBeanMethods = false)
  @ConfigurationPropertiesScan(basePackageClasses = TelegramWebhookProperties.class)
  static class ScannedProperties {}

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "http://example.org",
        "https://example.org:8080/hook",
        "https://user@example.org/hook",
        "https://example.org/#fragment",
        "https://"
      })
  void rejectsInvalidUrl(String value) {
    runner
        .withPropertyValues("app.channels.telegram.webhook.url=" + value)
        .run(context -> assertThat(context).hasFailed());
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "bad.secret", "secret with spaces"})
  void rejectsSecretWithoutExposingValue(String value) {
    runner
        .withPropertyValues("app.channels.telegram.webhook.secret-token=" + value)
        .run(context -> {
          assertThat(context).hasFailed();
          assertThat(context.getStartupFailure()).hasStackTraceContaining("secretValid");
          if (!value.isEmpty()) {
            assertThat(context.getStartupFailure())
                .hasStackTraceContaining("rejected value [false]");
            StringWriter stackTrace = new StringWriter();
            context.getStartupFailure().printStackTrace(new PrintWriter(stackTrace));
            assertThat(stackTrace.toString()).doesNotContain(value);
          }
        });
  }
}
