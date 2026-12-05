package ru.yandex.masterbot.domain.dialog;

/** Возможности мессенджера, влияющие на представление диалога. */
public record MessengerCapabilities(int maxTextLength, boolean supportsButtons) {

  public MessengerCapabilities {
    if (maxTextLength <= 0) {
      throw new IllegalArgumentException("максимальная длина сообщения должна быть положительной");
    }
  }
}
