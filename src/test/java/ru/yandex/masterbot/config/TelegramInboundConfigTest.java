package ru.yandex.masterbot.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.inbound.TelegramUpdateProcessor;
import ru.yandex.masterbot.adapter.telegram.inbound.TelegramUpdateSource;
import ru.yandex.masterbot.port.ButtonPayloadStore;

class TelegramInboundConfigTest {
  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withUserConfiguration(PropertiesConfiguration.class, TelegramInboundConfig.class)
          .withBean(TelegramClient.class, () -> mock(TelegramClient.class))
          .withBean(ButtonPayloadStore.class, () -> mock(ButtonPayloadStore.class))
          .withPropertyValues(
              "app.db.url=jdbc:test",
              "app.db.username=user",
              "app.db.password=password",
              "app.admin.token=admin",
              "app.intake.token=intake",
              "app.nats.url=nats://localhost:4222",
              "app.channels.telegram.token=test",
              "app.channels.telegram.base-url=https://api.telegram.org",
              "app.channels.yandex360.enabled=false",
              "app.managers-chat.channel=telegram",
              "app.evaluation.enabled=false");

  @ParameterizedTest
  @CsvSource({"false,polling,false,false", "true,polling,true,true", "true,webhook,true,false"})
  void registersOnlyEnabledStrategies(
      boolean enabled, String mode, boolean processor, boolean source) {
    runner
        .withPropertyValues(
            "app.channels.telegram.enabled=" + enabled, "app.channels.telegram.mode=" + mode)
        .run(context -> {
          assertThat(context).hasNotFailed();
          assertThat(context.containsBean("telegramUpdateProcessor")).isEqualTo(processor);
          assertThat(context.containsBean("telegramUpdateSource")).isEqualTo(source);
        });
  }

  @ParameterizedTest
  @MethodSource("modes")
  void interpretsModeConsistentlyWithAppProperties(String value, AppProperties.Mode expected) {
    runner
        .withPropertyValues("app.channels.telegram.enabled=true")
        .withInitializer(context -> {
          if (value != null) {
            context
                .getEnvironment()
                .getPropertySources()
                .addFirst(
                    new MapPropertySource("raw-mode", Map.of("app.channels.telegram.mode", value)));
          }
        })
        .run(context -> {
          assertThat(context).hasNotFailed().hasSingleBean(TelegramUpdateProcessor.class);
          assertThat(context.getBean(AppProperties.class).channels().telegram().mode())
              .isEqualTo(expected);
          assertThat(context.getBeansOfType(TelegramUpdateSource.class))
              .hasSize(expected == AppProperties.Mode.POLLING ? 1 : 0);
        });
  }

  private static Stream<Arguments> modes() {
    return Stream.of(
        Arguments.of(null, AppProperties.Mode.POLLING),
        Arguments.of("", AppProperties.Mode.POLLING),
        Arguments.of(" polling ", AppProperties.Mode.POLLING),
        Arguments.of("POLLING", AppProperties.Mode.POLLING),
        Arguments.of("poll-ing", AppProperties.Mode.POLLING),
        Arguments.of("webhook", AppProperties.Mode.WEBHOOK),
        Arguments.of(" WEBHOOK ", AppProperties.Mode.WEBHOOK),
        Arguments.of("web_hook", AppProperties.Mode.WEBHOOK));
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(AppProperties.class)
  static class PropertiesConfiguration {}
}
