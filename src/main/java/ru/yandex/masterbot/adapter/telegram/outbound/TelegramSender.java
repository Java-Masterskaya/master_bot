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
import ru.yandex.masterbot.port.MessengerSendException;
import ru.yandex.masterbot.port.MessengerSender;

/** Отправляет исходящие сообщения через Telegram Bot API. */
public final class TelegramSender implements MessengerSender {
  private final TelegramClient client;
  private final TelegramRateLimiter rateLimiter;

  public TelegramSender(TelegramClient client, TelegramRateLimiter rateLimiter) {
    this.client = Objects.requireNonNull(client);
    this.rateLimiter = Objects.requireNonNull(rateLimiter);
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
          message.target().chatId(), message.text(), toTelegramKeyboard(message.buttons()));
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new MessengerSendException("Telegram send was interrupted", exception);
    } catch (TelegramApiException exception) {
      throw new MessengerSendException("Telegram message could not be sent", exception);
    }
  }

  private TelegramInlineKeyboardMarkup toTelegramKeyboard(List<List<Button>> buttons) {
    if (buttons == null || buttons.isEmpty()) {
      return null;
    }

    List<List<TelegramInlineKeyboardButton>> rows =
        buttons.stream()
            .map(row ->
                row.stream()
                    .map(button ->
                        new TelegramInlineKeyboardButton(button.title(), button.payload()))
                    .toList())
            .toList();

    return new TelegramInlineKeyboardMarkup(rows);
  }
}
