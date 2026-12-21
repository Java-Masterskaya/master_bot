package ru.yandex.masterbot.adapter.telegram.outbound;

import ru.yandex.masterbot.port.MessengerCapabilities;

/** Ограничения Telegram для подготовки исходящих сообщений. */
public final class TelegramMessengerCapabilities implements MessengerCapabilities {
  private static final int MAX_TEXT_LENGTH = 4096;

  @Override
  public int maxTextLength() {
    return MAX_TEXT_LENGTH;
  }

  @Override
  public boolean supportsButtons() {
    return true;
  }

  @Override
  public boolean supportsIdempotency() {
    return false;
  }

  @Override
  public String escapeUserText(String text) {
    return text;
  }
}
