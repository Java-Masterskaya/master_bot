package ru.yandex.masterbot.testing;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.port.ChannelAdapter;
import ru.yandex.masterbot.port.MessengerCapabilities;
import ru.yandex.masterbot.port.MessengerSendException;
import ru.yandex.masterbot.port.MessengerSender;
import ru.yandex.masterbot.port.SendErrorClassifier;
import ru.yandex.masterbot.port.SendFailureKind;
import ru.yandex.masterbot.port.UpdateSource;

public class FakeMessenger
    implements ChannelAdapter,
        UpdateSource,
        MessengerSender,
        MessengerCapabilities,
        SendErrorClassifier {

  private static final int DEFAULT_MAX_TEXT_LENGTH = 4096;

  private final Queue<IncomingEvent> events = new ArrayDeque<>();
  private final List<OutgoingMessage> sentMessages = new ArrayList<>();

  private MessengerSendException sendFailure;
  private SendFailureKind sendFailureKind = SendFailureKind.PERMANENT;

  private long cursor;

  private final Channel channel;

  public FakeMessenger(Channel channel) {
    this.channel = Objects.requireNonNull(channel, "канал не должен быть null");
  }

  public synchronized void addEvent(IncomingEvent event) {
    events.add(Objects.requireNonNull(event, "событие не должно быть null"));
  }

  @Override
  public synchronized Batch fetch(String currentCursor) {
    List<IncomingEvent> batch = new ArrayList<>(events);
    events.clear();
    cursor++;

    return new Batch(batch, Long.toString(cursor));
  }

  @Override
  public synchronized void send(OutgoingMessage message) throws MessengerSendException {
    if (sendFailure != null) {
      throw sendFailure;
    }

    sentMessages.add(Objects.requireNonNull(message, "сообщение не должно быть null"));
  }

  public synchronized List<OutgoingMessage> sentMessages() {
    return List.copyOf(sentMessages);
  }

  public synchronized void failSendingWith(
      MessengerSendException exception, SendFailureKind failureKind) {

    sendFailure = Objects.requireNonNull(exception, "ошибка отправки не должна быть null");
    sendFailureKind = Objects.requireNonNull(failureKind, "тип ошибки не должен быть null");
  }

  public synchronized void allowSending() {
    sendFailure = null;
    sendFailureKind = SendFailureKind.PERMANENT;
  }

  public synchronized void clear() {
    events.clear();
    sentMessages.clear();
    allowSending();
    cursor = 0;
  }

  // --- MessengerCapabilities ---

  @Override
  public int maxTextLength() {
    return DEFAULT_MAX_TEXT_LENGTH;
  }

  @Override
  public boolean supportsButtons() {
    return true;
  }

  @Override
  public boolean supportsIdempotency() {
    return true;
  }

  @Override
  public String escapeUserText(String text) {
    return text;
  }

  // --- SendErrorClassifier ---

  @Override
  public synchronized SendFailureKind classify(MessengerSendException exception) {
    Objects.requireNonNull(exception, "ошибка отправки не должна быть null");

    if (exception == sendFailure) {
      return sendFailureKind;
    }

    // Запасной вариант: то же сообщение — скорее всего, тот же сбой.
    return sendFailure != null && Objects.equals(exception.getMessage(), sendFailure.getMessage())
        ? sendFailureKind
        : SendFailureKind.PERMANENT;
  }

  // --- ChannelAdapter ---

  @Override
  public Channel channel() {
    return channel;
  }

  @Override
  public MessengerSender sender() {
    return this;
  }

  @Override
  public MessengerCapabilities capabilities() {
    return this;
  }

  @Override
  public SendErrorClassifier classifier() {
    return this;
  }

  @Override
  public UpdateSource updateSource() {
    return this;
  }
}
