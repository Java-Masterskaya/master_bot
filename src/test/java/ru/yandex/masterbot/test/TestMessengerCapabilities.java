package ru.yandex.masterbot.test;

import ru.yandex.masterbot.port.MessengerCapabilities;

public record TestMessengerCapabilities(
    int maxTextLength, boolean supportsButtons, boolean supportsIdempotency)
    implements MessengerCapabilities {
  @Override
  public String escapeUserText(String text) {
    return text;
  }
}
