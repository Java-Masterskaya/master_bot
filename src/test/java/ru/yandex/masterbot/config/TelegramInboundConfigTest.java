package ru.yandex.masterbot.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import ru.yandex.masterbot.adapter.telegram.TelegramChannelAdapter;
import ru.yandex.masterbot.adapter.telegram.TelegramUpdateSource;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.inbound.TelegramUpdateProcessor;
import ru.yandex.masterbot.adapter.telegram.webhook.TelegramDeliveryLifecycle;
import ru.yandex.masterbot.adapter.yandex360.YandexChannelAdapter;
import ru.yandex.masterbot.adapter.yandex360.client.YandexClient;
import ru.yandex.masterbot.adapter.yandex360.inbound.YandexUpdateSource;
import ru.yandex.masterbot.adapter.yandex360.outbound.YandexMessengerCapabilities;
import ru.yandex.masterbot.adapter.yandex360.outbound.YandexMessengerSender;
import ru.yandex.masterbot.adapter.yandex360.outbound.YandexSendErrorClassifier;
import ru.yandex.masterbot.application.channel.ChannelCursorStore;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth;
import ru.yandex.masterbot.application.channel.ChannelPollingLifecycle;
import ru.yandex.masterbot.application.channel.ChannelRegistry;
import ru.yandex.masterbot.application.channel.IncomingEventProcessor;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.port.ButtonPayloadStore;
import ru.yandex.masterbot.port.ChannelAdapter;
import ru.yandex.masterbot.port.ChannelLock;
import ru.yandex.masterbot.port.UpdateSource;

class TelegramInboundConfigTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withUserConfiguration(
              PropertiesConfiguration.class,
              TelegramInboundConfig.class,
              TelegramOutboundConfig.class,
              TelegramDeliveryConfig.class,
              TelegramUpdateSource.class,
              TelegramChannelAdapter.class,
              PollingConfiguration.class,
              ChannelRegistry.class,
              MessengerConfiguration.class)
          .withBean(ChannelCursorStore.class, () -> mock(ChannelCursorStore.class))
          .withBean(IncomingEventProcessor.class, () -> mock(IncomingEventProcessor.class))
          .withBean(ChannelLock.class, () -> mock(ChannelLock.class))
          .withBean(ChannelPollingHealth.class, ChannelPollingHealth::new)
          .withBean(TelegramClient.class, () -> mock(TelegramClient.class))
          .withBean(ButtonPayloadStore.class, () -> mock(ButtonPayloadStore.class))
          .withPropertyValues(
              "app.db.url=jdbc:test",
              "app.db.username=user",
              "app.db.password=password",
              "app.admin.token=admin",
              "app.intake.token=intake",
              "app.nats.url=nats://localhost:4222",
              "app.polling.initial-backoff=1s",
              "app.polling.max-backoff=30s",
              "app.polling.idle-delay=250ms",
              "app.polling.stop-timeout=10s",
              "app.polling.backoff-jitter=0.2",
              "app.channels.telegram.token=test",
              "app.channels.telegram.webhook.url=https://example.org/hook",
              "app.channels.telegram.webhook.secret-token=secret",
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

          assertThat(context.getBeansOfType(UpdateSource.class)).hasSize(source ? 1 : 0);

          assertThat(context.getBeansOfType(ChannelPollingLifecycle.class)).hasSize(source ? 1 : 0);

          assertThat(context.getBean(ChannelRegistry.class).contains(Channel.TELEGRAM))
              .isEqualTo(enabled);

          if (enabled) {
            ChannelAdapter adapter =
                context.getBean(ChannelRegistry.class).getRequired(Channel.TELEGRAM);

            assertThat(adapter.channel()).isEqualTo(Channel.TELEGRAM);

            if (source) {
              assertThat(adapter.updateSource())
                  .isSameAs(context.getBean(TelegramUpdateSource.class));
            } else {
              assertThat(adapter.updateSource()).isNull();
            }
          }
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

          boolean polling = expected == AppProperties.Mode.POLLING;

          assertThat(context.getBeansOfType(TelegramUpdateSource.class)).hasSize(polling ? 1 : 0);

          assertThat(context.getBeansOfType(ChannelPollingLifecycle.class))
              .hasSize(polling ? 1 : 0);

          assertThat(context.getBean(ChannelRegistry.class).contains(Channel.TELEGRAM)).isTrue();

          ChannelAdapter adapter =
              context.getBean(ChannelRegistry.class).getRequired(Channel.TELEGRAM);

          assertThat(adapter.updateSource() != null).isEqualTo(polling);
        });
  }

  @Test
  void deletionFailureDoesNotFailContextOrStopPolling() {
    runner
        .withAllowBeanDefinitionOverriding(true)
        .withBean(
            ChannelLock.class,
            () -> {
              ChannelLock lock = mock(ChannelLock.class);
              when(lock.tryAcquire(Channel.TELEGRAM)).thenReturn(true);
              when(lock.isHeld(Channel.TELEGRAM)).thenReturn(true);
              return lock;
            })
        .withPropertyValues(
            "app.channels.telegram.enabled=true", "app.channels.telegram.mode=polling")
        .withBean(
            TelegramClient.class,
            () -> {
              TelegramClient client = mock(TelegramClient.class);
              org.mockito.Mockito.doThrow(new IllegalStateException("secret"))
                  .when(client)
                  .deleteWebhook();
              return client;
            })
        .run(context -> {
          assertThat(context).hasNotFailed();
          verify(context.getBean(TelegramClient.class), timeout(3000).atLeastOnce())
              .deleteWebhook();
          await()
              .atMost(Duration.ofSeconds(3))
              .untilAsserted(() ->
                  assertThat(
                          context
                              .getBean(ChannelPollingHealth.class)
                              .snapshot(Channel.TELEGRAM)
                              .lastError())
                      .isEqualTo("Telegram webhook deletion failed"));
          assertThat(context.getBean(ChannelPollingLifecycle.class).isRunning()).isTrue();
          assertThat(context.getBean(TelegramDeliveryLifecycle.class).isReady()).isTrue();
        });
  }

  @Test
  void deletionFailureLeavesYandexPollingRunning() {
    runner
        .withAllowBeanDefinitionOverriding(true)
        .withBean(
            ChannelLock.class,
            () -> {
              ChannelLock lock = mock(ChannelLock.class);
              when(lock.tryAcquire(Channel.TELEGRAM)).thenReturn(true);
              when(lock.isHeld(Channel.TELEGRAM)).thenReturn(true);
              return lock;
            })
        .withUserConfiguration(
            YandexUpdateSource.class,
            YandexChannelAdapter.class,
            YandexMessengerSender.class,
            YandexMessengerCapabilities.class,
            YandexSendErrorClassifier.class)
        .withBean(YandexClient.class, () -> mock(YandexClient.class))
        .withPropertyValues(
            "app.channels.telegram.enabled=true",
            "app.channels.telegram.mode=polling",
            "app.channels.yandex360.enabled=true",
            "app.channels.yandex360.token=test",
            "app.channels.yandex360.base-url=https://example.org")
        .withBean(
            TelegramClient.class,
            () -> {
              TelegramClient client = mock(TelegramClient.class);
              org.mockito.Mockito.doThrow(new IllegalStateException()).when(client).deleteWebhook();
              return client;
            })
        .run(context -> {
          assertThat(context).hasNotFailed();
          verify(context.getBean(TelegramClient.class), timeout(3000).atLeastOnce())
              .deleteWebhook();
          assertThat(
                  context
                      .getBean("telegramPollingLifecycle", ChannelPollingLifecycle.class)
                      .isRunning())
              .isTrue();
          assertThat(
                  context
                      .getBean("yandexPollingLifecycle", ChannelPollingLifecycle.class)
                      .isRunning())
              .isTrue();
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
  @ConfigurationPropertiesScan(basePackageClasses = AppProperties.class)
  static class PropertiesConfiguration {}
}
