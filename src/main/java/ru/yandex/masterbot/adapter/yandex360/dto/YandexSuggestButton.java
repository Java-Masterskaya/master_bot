package ru.yandex.masterbot.adapter.yandex360.dto;

import java.util.List;

/** Кнопка-подсказка с серверной директивой. */
public record YandexSuggestButton(String title, List<YandexServerActionDirective> directives) {

  public YandexSuggestButton {
    directives = directives == null ? List.of() : List.copyOf(directives);
  }
}
