package ru.yandex.masterbot.application.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Locale;
import ru.yandex.masterbot.application.channel.ChannelRegistry;
import ru.yandex.masterbot.application.channel.exception.ChannelNotAvailableException;
import ru.yandex.masterbot.domain.channel.Button;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.port.MessengerSendException;
import ru.yandex.masterbot.port.MessengerSender;
import ru.yandex.masterbot.port.SendErrorClassifier;
import ru.yandex.masterbot.port.SendFailureKind;

/** Связывает обработчик исходящих сообщений с адаптером канала и классификатором ошибок. */
public record OutboxMessageHandler(
    String eventType, ChannelRegistry registry, ObjectMapper objectMapper)
    implements OutboxHandler {

  @Override
  public void deliver(OutboxEvent event) throws DeliveryException, DeliveryDeferredException {
    OutgoingMessage message;
    try {
      Channel channel = Channel.valueOf(event.channel().toUpperCase(Locale.ROOT));
      List<List<Button>> buttons =
          objectMapper.readValue(event.buttonsJson(), new TypeReference<>() {});
      message =
          new OutgoingMessage(
              new Target(channel, event.recipient()),
              event.text(),
              buttons,
              event.idempotencyKey());
    } catch (JsonProcessingException | IllegalArgumentException e) {
      throw new DeliveryException(SendFailureKind.PERMANENT, "Invalid outbox message", e);
    }

    MessengerSender sender;
    SendErrorClassifier classifier;
    try {
      sender = registry.sender(message.target().channel());
      classifier = registry.classifier(message.target().channel());
    } catch (ChannelNotAvailableException e) {
      throw new DeliveryDeferredException("Message channel is unavailable", e);
    }

    try {
      sender.send(message);
    } catch (MessengerSendException e) {
      throw new DeliveryException(
          classifier.classify(e),
          classifier.retryAfter(e).orElse(null),
          "Messenger delivery failed",
          e);
    }
  }
}
