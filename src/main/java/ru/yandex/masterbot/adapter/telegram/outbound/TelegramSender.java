package ru.yandex.masterbot.adapter.telegram.outbound;

import java.util.List;
import java.util.Objects;
import ru.yandex.masterbot.adapter.telegram.client.TelegramApiException;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramInlineKeyboardButton;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramInlineKeyboardMarkup;
import ru.yandex.masterbot.domain.channel.Button;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.port.ButtonPayloadStore;
import ru.yandex.masterbot.port.MessengerSendException;
import ru.yandex.masterbot.port.MessengerSender;

/** Отправляет исходящие сообщения через Telegram Bot API. */
public final class TelegramSender implements MessengerSender {
  private final TelegramClient client;
  private final TelegramRateLimiter rateLimiter;
  private final ButtonPayloadStore payloadStore;

  public TelegramSender(
      TelegramClient client, TelegramRateLimiter rateLimiter, ButtonPayloadStore payloadStore) {
    this.client = Objects.requireNonNull(client);
    this.rateLimiter = Objects.requireNonNull(rateLimiter);
    this.payloadStore = Objects.requireNonNull(payloadStore);
  }

  @Override
  public void send(OutgoingMessage message) throws MessengerSendException {
    Objects.requireNonNull(message, "message");

    if (message.target().channel() != Channel.TELEGRAM) {
      throw new MessengerSendException(
          "Telegram sender received a message for another channel",
          new IllegalArgumentException("Unsupported channel: " + message.target().channel()));
    }

    try {
      rateLimiter.acquire(message.target().chatId());
      client.sendMessage(
          message.target().chatId(),
          message.text(),
          toTelegramKeyboard(message.target(), message.buttons()));
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new MessengerSendException("Telegram send was interrupted", exception);
    } catch (TelegramApiException exception) {
      throw new MessengerSendException("Telegram message could not be sent", exception);
    }
  }

  private TelegramInlineKeyboardMarkup toTelegramKeyboard(
      Target target, List<List<Button>> buttons) {
    if (buttons == null || buttons.isEmpty()) {
      return null;
    }

    List<List<TelegramInlineKeyboardButton>> rows =
        buttons.stream()
            .map(row ->
                row.stream()
                    .map(button -> {
                      String token = payloadStore.save(target, button.actionId(), button.payload());
                      return new TelegramInlineKeyboardButton(button.title(), token);
                    })
                    .toList())
            .toList();

    return new TelegramInlineKeyboardMarkup(rows);
  }
}
