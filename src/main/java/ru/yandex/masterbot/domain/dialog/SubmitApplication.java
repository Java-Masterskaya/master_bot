package ru.yandex.masterbot.domain.dialog;

import java.util.Objects;
import ru.yandex.masterbot.domain.brief.Brief;

/** Намерение передать заполненный бриф на создание заявки. */
public record SubmitApplication(Brief brief) {

  public SubmitApplication {
    Objects.requireNonNull(brief, "бриф не должен быть null");
  }
}
