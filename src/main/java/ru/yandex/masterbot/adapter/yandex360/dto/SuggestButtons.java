package ru.yandex.masterbot.adapter.yandex360.dto;

import java.util.List;

/** Контейнер кнопок-подсказок Яндекс 360. */
public record SuggestButtons(String layout, List<List<YandexSuggestButton>> buttons) {

  public SuggestButtons {
    buttons = buttons == null ? List.of() : buttons.stream().map(List::copyOf).toList();
  }
}
