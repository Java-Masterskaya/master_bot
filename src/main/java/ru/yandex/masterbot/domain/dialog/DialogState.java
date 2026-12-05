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
    DialogPhase phase) {

  public DialogState {
    Objects.requireNonNull(currentField, "текущий вопрос не должен быть null");
    Objects.requireNonNull(answers, "ответы не должны быть null");
    Objects.requireNonNull(lastActivityAt, "время активности не должно быть null");
    Objects.requireNonNull(target, "адресат не должен быть null");
    Objects.requireNonNull(phase, "этап диалога не должен быть null");

    if (draftVersion < 0) {
      throw new IllegalArgumentException("версия черновика не может быть отрицательной");
    }

    EnumMap<BriefField, String> copy = new EnumMap<>(BriefField.class);
    copy.putAll(answers);
    answers = Collections.unmodifiableMap(copy);

    boolean hasAllAnswers = answers.size() == BriefField.values().length;

    if ((phase == DialogPhase.REVIEW
            || phase == DialogPhase.SELECTING_FIELD
            || phase == DialogPhase.SUBMITTED
            || phase == DialogPhase.CANCELLED)
        && !hasAllAnswers) {
      throw new IllegalArgumentException("для этого этапа диалога необходимы все ответы");
    }

    if (phase == DialogPhase.ASKING && answers.containsKey(currentField)) {
      throw new IllegalArgumentException("текущий вопрос уже имеет ответ");
    }

    if (phase == DialogPhase.EDITING && !answers.containsKey(currentField)) {
      throw new IllegalArgumentException("редактируемое поле должно иметь прежний ответ");
    }
  }

  /**
   * Совместимый конструктор для существующих сценариев заполнения.
   *
   * @deprecated Используйте конструктор с {@link DialogPhase}.
   */
  @Deprecated(forRemoval = false)
  public DialogState(
      BriefField currentField,
      Map<BriefField, String> answers,
      long draftVersion,
      Instant lastActivityAt,
      Target target,
      boolean completed) {
    this(
        currentField,
        answers,
        draftVersion,
        lastActivityAt,
        target,
        completed ? DialogPhase.SUBMITTED : DialogPhase.ASKING);
  }

  /** Возвращает признак окончательного завершения диалога. */
  public boolean completed() {
    return phase == DialogPhase.SUBMITTED || phase == DialogPhase.CANCELLED;
  }
}
