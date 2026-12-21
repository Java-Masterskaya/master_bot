package ru.yandex.masterbot.application.cannel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import ru.yandex.masterbot.adapter.common.DefaultSendErrorClassifier;
import ru.yandex.masterbot.application.channel.ChannelRegistry;
import ru.yandex.masterbot.application.channel.exception.ChannelNotAvailableException;
import ru.yandex.masterbot.application.channel.exception.UpdateSourceUnavailableException;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.port.ChannelAdapter;
import ru.yandex.masterbot.port.MessengerCapabilities;
import ru.yandex.masterbot.port.MessengerSender;
import ru.yandex.masterbot.port.SendErrorClassifier;
import ru.yandex.masterbot.port.UpdateSource;

class ChannelRegistryTest {

  private static final Channel TELEGRAM = Channel.TELEGRAM;
  private static final Channel YANDEX360 = Channel.YANDEX360;

  private final MessengerSender telegramSender = message -> {};
  private final MessengerCapabilities telegramCapabilities =
      new TestMessengerCapabilities(4096, true, true);
  private final SendErrorClassifier telegramClassifier = new DefaultSendErrorClassifier();
  private final UpdateSource telegramUpdateSource = new TestUpdateSource(TELEGRAM);

  private final MessengerSender yandexSender = message -> {};
  private final MessengerCapabilities yandexCapabilities =
      new TestMessengerCapabilities(2048, false, false);
  private final SendErrorClassifier yandexClassifier = new DefaultSendErrorClassifier();
  private final UpdateSource yandexUpdateSource = new TestUpdateSource(YANDEX360);

  @Test
  void registersOnlyEnabledAdapters() {
    AppProperties properties =
        properties(true, false, AppProperties.Mode.POLLING, AppProperties.Mode.POLLING);

    ChannelAdapter telegramAdapter =
        adapter(
            TELEGRAM,
            telegramSender,
            telegramCapabilities,
            telegramClassifier,
            telegramUpdateSource);

    ChannelAdapter yandexAdapter =
        adapter(YANDEX360, yandexSender, yandexCapabilities, yandexClassifier, yandexUpdateSource);

    ChannelRegistry registry =
        new ChannelRegistry(List.of(telegramAdapter, yandexAdapter), properties);

    // Выключенный канал не должен присутствовать в реестре.
    assertThat(registry.contains(TELEGRAM)).isTrue();
    assertThat(registry.contains(YANDEX360)).isFalse();

    assertThat(registry.getAll()).containsExactly(telegramAdapter);

    // Проверяем, что обращение к выключенному каналу даёт понятную ошибку.
    assertThatThrownBy(() -> registry.sender(YANDEX360))
        .isInstanceOf(ChannelNotAvailableException.class)
        .hasMessageContaining("YANDEX360");
  }

  @Test
  void returnsDependenciesForEnabledChannel() {
    AppProperties properties =
        properties(true, false, AppProperties.Mode.POLLING, AppProperties.Mode.POLLING);

    ChannelAdapter telegramAdapter =
        adapter(
            TELEGRAM,
            telegramSender,
            telegramCapabilities,
            telegramClassifier,
            telegramUpdateSource);

    ChannelRegistry registry = new ChannelRegistry(List.of(telegramAdapter), properties);

    assertThat(registry.sender(TELEGRAM)).isSameAs(telegramSender);
    assertThat(registry.capabilities(TELEGRAM)).isSameAs(telegramCapabilities);
    assertThat(registry.classifier(TELEGRAM)).isSameAs(telegramClassifier);
    assertThat(registry.updateSource(TELEGRAM)).isSameAs(telegramUpdateSource);
  }

  @Test
  void allOperationsFailForDisabledChannel() {
    AppProperties properties =
        properties(true, false, AppProperties.Mode.POLLING, AppProperties.Mode.POLLING);

    ChannelAdapter telegramAdapter =
        adapter(
            TELEGRAM,
            telegramSender,
            telegramCapabilities,
            telegramClassifier,
            telegramUpdateSource);

    ChannelRegistry registry = new ChannelRegistry(List.of(telegramAdapter), properties);

    assertThat(registry.contains(YANDEX360)).isFalse();

    assertThatThrownBy(() -> registry.sender(YANDEX360))
        .isInstanceOf(ChannelNotAvailableException.class);

    assertThatThrownBy(() -> registry.capabilities(YANDEX360))
        .isInstanceOf(ChannelNotAvailableException.class);

    assertThatThrownBy(() -> registry.classifier(YANDEX360))
        .isInstanceOf(ChannelNotAvailableException.class);

    assertThatThrownBy(() -> registry.updateSource(YANDEX360))
        .isInstanceOf(ChannelNotAvailableException.class);
  }

  @ParameterizedTest
  @MethodSource("channelModes")
  void selectsUpdateSourceAccordingToChannelMode(
      Channel channel, AppProperties.Mode mode, boolean pollingAvailable) {

    // Оба канала включены. Меняем режим только у проверяемого канала.
    AppProperties.Mode telegramMode = channel == TELEGRAM ? mode : AppProperties.Mode.POLLING;

    AppProperties.Mode yandexMode = channel == YANDEX360 ? mode : AppProperties.Mode.POLLING;

    AppProperties properties = properties(true, true, telegramMode, yandexMode);

    // Для WEBHOOK polling-источник соответствующего канала отсутствует.
    UpdateSource telegramSource =
        telegramMode == AppProperties.Mode.POLLING ? telegramUpdateSource : null;

    UpdateSource yandexSource =
        yandexMode == AppProperties.Mode.POLLING ? yandexUpdateSource : null;

    ChannelAdapter telegramAdapter =
        adapter(TELEGRAM, telegramSender, telegramCapabilities, telegramClassifier, telegramSource);

    ChannelAdapter yandexAdapter =
        adapter(YANDEX360, yandexSender, yandexCapabilities, yandexClassifier, yandexSource);

    ChannelRegistry registry =
        new ChannelRegistry(List.of(telegramAdapter, yandexAdapter), properties);

    // Режим получения обновлений не влияет на регистрацию самого адаптера.
    assertThat(registry.contains(TELEGRAM)).isTrue();
    assertThat(registry.contains(YANDEX360)).isTrue();

    UpdateSource expectedSource = channel == TELEGRAM ? telegramUpdateSource : yandexUpdateSource;

    if (pollingAvailable) {
      assertThat(registry.updateSource(channel)).isSameAs(expectedSource);
    } else {
      assertThatThrownBy(() -> registry.updateSource(channel))
          .isInstanceOf(UpdateSourceUnavailableException.class)
          .hasMessageContaining("WEBHOOK");
    }
  }

  static Stream<Arguments> channelModes() {
    return Stream.of(
        Arguments.of(TELEGRAM, AppProperties.Mode.POLLING, true),
        Arguments.of(TELEGRAM, AppProperties.Mode.WEBHOOK, false),
        Arguments.of(YANDEX360, AppProperties.Mode.POLLING, true),
        Arguments.of(YANDEX360, AppProperties.Mode.WEBHOOK, false));
  }

  @Test
  void throwsExceptionWhenEnabledChannelHasNoAdapter() {
    AppProperties properties =
        properties(true, true, AppProperties.Mode.POLLING, AppProperties.Mode.POLLING);

    ChannelAdapter telegramAdapter =
        adapter(
            TELEGRAM,
            telegramSender,
            telegramCapabilities,
            telegramClassifier,
            telegramUpdateSource);

    // Yandex360 включён, но его адаптер не передан в реестр.
    assertThatThrownBy(() -> new ChannelRegistry(List.of(telegramAdapter), properties))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("YANDEX360");
  }

  private static ChannelAdapter adapter(
      Channel channel,
      MessengerSender sender,
      MessengerCapabilities capabilities,
      SendErrorClassifier classifier,
      UpdateSource updateSource) {

    return new ChannelAdapter() {
      @Override
      public Channel channel() {
        return channel;
      }

      @Override
      public MessengerSender sender() {
        return sender;
      }

      @Override
      public MessengerCapabilities capabilities() {
        return capabilities;
      }

      @Override
      public SendErrorClassifier classifier() {
        return classifier;
      }

      @Override
      public UpdateSource updateSource() {
        return updateSource;
      }
    };
  }

  private static AppProperties properties(
      boolean telegramEnabled,
      boolean yandexEnabled,
      AppProperties.Mode telegramMode,
      AppProperties.Mode yandexMode) {

    return new AppProperties(
        null, // db
        null, // admin
        null, // intake
        null, // nats
        new AppProperties.Channels(
            new AppProperties.Channel(telegramEnabled, null, null, telegramMode),
            new AppProperties.Channel(yandexEnabled, null, null, yandexMode)),
        null, // polling
        null, // managersChat
        null // evaluation
        );
  }

  private record TestMessengerCapabilities(
      int maxTextLength, boolean supportsButtons, boolean supportsIdempotency)
      implements MessengerCapabilities {
    @Override
    public String escapeUserText(String text) {
      return text;
    }
  }

  private record TestUpdateSource(Channel channel) implements UpdateSource {

    @Override
    public Batch fetch(String cursor) {
      return new Batch(List.of(), cursor);
    }
  }
}
