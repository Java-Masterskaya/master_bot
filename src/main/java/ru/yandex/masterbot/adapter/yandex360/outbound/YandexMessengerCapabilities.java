package ru.yandex.masterbot.adapter.yandex360.outbound;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.port.MessengerCapabilities;

/** Возможности отправки сообщений через Яндекс 360. */
@Component("yandexMessengerCapabilities")
@ConditionalOnProperty(prefix = "app.channels.yandex360", name = "enabled", havingValue = "true")
public class YandexMessengerCapabilities implements MessengerCapabilities {

  private static final int MAX_TEXT_LENGTH = 6000;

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
    return true;
  }

  // TODO(OUT-02): Уточнить правила экранирования разметки в Bot API Yandex360.
  @Override
  public String escapeUserText(String text) {
    return text;
  }
}
