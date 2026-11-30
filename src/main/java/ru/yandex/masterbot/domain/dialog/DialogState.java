package ru.yandex.masterbot.domain.dialog;

import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.channel.Target;

/** Неизменяемое состояние диалога заполнения брифа. */
public record DialogState(
    BriefField currentField,
    Map<BriefField, String> answers,
    long draftVersion,
    Instant lastActivityAt,
    Target target,
    boolean completed) {

  public DialogState {
    Objects.requireNonNull(currentField, "текущий вопрос не должен быть null");
    Objects.requireNonNull(answers, "ответы не должны быть null");
    Objects.requireNonNull(lastActivityAt, "время активности не должно быть null");
    Objects.requireNonNull(target, "адресат не должен быть null");

    if (draftVersion < 0) {
      throw new IllegalArgumentException("версия черновика не может быть отрицательной");
    }

    EnumMap<BriefField, String> copy = new EnumMap<>(BriefField.class);
    copy.putAll(answers);
    answers = Collections.unmodifiableMap(copy);

    if (completed && answers.size() != BriefField.values().length) {
      throw new IllegalArgumentException("завершённый диалог должен содержать все ответы");
    }

    if (!completed && answers.containsKey(currentField)) {
      throw new IllegalArgumentException("текущий вопрос уже имеет ответ");
    }
  }
}
