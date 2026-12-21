package ru.yandex.masterbot.adapter.common;

import ru.yandex.masterbot.port.MessengerCapabilities;

/** Возможности мессенджера по умолчанию. */
public record DefaultMessengerCapabilities(
    int maxTextLength, boolean supportsButtons, boolean supportsIdempotency)
    implements MessengerCapabilities {

  public DefaultMessengerCapabilities {
    if (maxTextLength <= 0) {
      throw new IllegalArgumentException("максимальная длина сообщения должна быть положительной");
    }
  }

  @Override
  public String escapeUserText(String text) {
    return text;
  }
}
