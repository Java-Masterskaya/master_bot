package ru.yandex.masterbot.application.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import ru.yandex.masterbot.application.channel.ChannelRegistry;
import ru.yandex.masterbot.application.channel.exception.ChannelNotAvailableException;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.port.ChannelAdapter;
import ru.yandex.masterbot.port.MessengerCapabilities;
import ru.yandex.masterbot.port.MessengerSender;
import ru.yandex.masterbot.port.SendErrorClassifier;
import ru.yandex.masterbot.port.SendFailureKind;
import ru.yandex.masterbot.port.UpdateSource;

class OutboxMessageHandlerTest {

  private final AtomicInteger sends = new AtomicInteger();

  @ParameterizedTest
  @CsvSource({"unknown, []", "telegram, invalid-json"})
  void rejectsInvalidMessageAsPermanentFailure(String channel, String buttons) {
    OutboxMessageHandler handler = createHandler(true);

    assertThatThrownBy(() -> handler.deliver(createEvent(channel, buttons)))
        .isInstanceOfSatisfying(
            OutboxHandler.DeliveryException.class,
            error -> assertThat(error.kind()).isEqualTo(SendFailureKind.PERMANENT));
    assertThat(sends.get()).isZero();
  }

  @Test
  void rejectsDisabledChannelWithoutSending() {
    OutboxMessageHandler handler = createHandler(false);

    assertThatThrownBy(() -> handler.deliver(createEvent("telegram", "[]")))
        .isInstanceOf(OutboxHandler.DeliveryDeferredException.class)
        .hasCauseInstanceOf(ChannelNotAvailableException.class);
    assertThat(sends.get()).isZero();
  }

  private OutboxMessageHandler createHandler(boolean enabled) {
    AppProperties.Channel telegram =
        new AppProperties.Channel(
            enabled, "https://example.org", "test-token", AppProperties.Mode.POLLING);
    AppProperties.Channel yandex =
        new AppProperties.Channel(false, null, null, AppProperties.Mode.POLLING);
    AppProperties properties =
        new AppProperties(
            null, null, null, null, new AppProperties.Channels(telegram, yandex), null, null, null);
    ChannelAdapter adapter =
        new TestAdapter(
            Channel.TELEGRAM,
            message -> sends.incrementAndGet(),
            null,
            error -> SendFailureKind.PERMANENT,
            null);
    ChannelRegistry registry = new ChannelRegistry(List.of(adapter), properties);

    return new OutboxMessageHandler("DIALOG_MESSAGE", registry, new ObjectMapper());
  }

  private static OutboxEvent createEvent(String channel, String buttons) {
    return new OutboxEvent(
        UUID.randomUUID(),
        "DIALOG_MESSAGE",
        channel,
        "chat",
        "text",
        buttons,
        "test-key",
        0,
        null,
        Instant.EPOCH,
        null);
  }

  private record TestAdapter(
      Channel channel,
      MessengerSender sender,
      MessengerCapabilities capabilities,
      SendErrorClassifier classifier,
      UpdateSource updateSource)
      implements ChannelAdapter {}
}
