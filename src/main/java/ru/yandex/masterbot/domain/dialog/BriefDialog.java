package ru.yandex.masterbot.domain.dialog;

import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.domain.channel.Target;

/** Чистая логика диалога последовательного заполнения брифа. */
public class BriefDialog {

  private static final String GREETING = "Здравствуйте! Давайте заполним бриф проекта.";
  private static final String UNSUPPORTED_MESSAGE =
      "Пожалуйста, отправьте текстовый ответ. Файлы и стикеры пока не поддерживаются.";
  private static final String COMPLETED_MESSAGE = "Спасибо! Бриф заполнен. Все ответы сохранены.";

  public DialogResult start(Target target, Instant now) {
    Objects.requireNonNull(target, "адресат не должен быть null");
    Objects.requireNonNull(now, "время не должно быть null");

    DialogState state = new DialogState(BriefField.PROJECT_NAME, Map.of(), 0, now, target, false);

    return new DialogResult(
        state,
        List.of(message(target, GREETING), message(target, BriefField.PROJECT_NAME.question())));
  }

  public DialogResult handle(DialogState state, IncomingEvent event, Instant now) {
    Objects.requireNonNull(state, "состояние не должно быть null");
    Objects.requireNonNull(event, "событие не должно быть null");
    Objects.requireNonNull(now, "время не должно быть null");

    if (!state.target().channel().equals(event.channel())
        || !state.target().chatId().equals(event.from().chatId())) {
      return new DialogResult(state, List.of());
    }

    DialogState activeState = withActivity(state, now);

    if (activeState.completed()) {
      return new DialogResult(
          activeState, List.of(message(activeState.target(), COMPLETED_MESSAGE)));
    }

    if (event instanceof IncomingEvent.Unsupported) {
      return new DialogResult(
          activeState,
          List.of(
              message(
                  activeState.target(),
                  UNSUPPORTED_MESSAGE + "\n" + activeState.currentField().question())));
    }

    if (!(event instanceof IncomingEvent.Text text)) {
      return new DialogResult(activeState, List.of());
    }

    String answer = text.text().trim();
    BriefField field = activeState.currentField();

    if (!field.isValid(answer)) {
      String errorMessage = field.errorHint() + "\n" + field.question();
      return new DialogResult(activeState, List.of(message(activeState.target(), errorMessage)));
    }

    Map<BriefField, String> answers = new EnumMap<>(BriefField.class);
    answers.putAll(activeState.answers());
    answers.put(field, answer);

    long nextVersion = activeState.draftVersion() + 1;
    BriefField[] fields = BriefField.values();
    int nextIndex = field.ordinal() + 1;

    if (nextIndex == fields.length) {
      DialogState completedState =
          new DialogState(field, answers, nextVersion, now, activeState.target(), true);

      return new DialogResult(
          completedState, List.of(message(activeState.target(), COMPLETED_MESSAGE)));
    }

    BriefField nextField = fields[nextIndex];
    DialogState nextState =
        new DialogState(nextField, answers, nextVersion, now, activeState.target(), false);

    return new DialogResult(
        nextState, List.of(message(activeState.target(), nextField.question())));
  }

  private static DialogState withActivity(DialogState state, Instant now) {
    return new DialogState(
        state.currentField(),
        state.answers(),
        state.draftVersion(),
        now,
        state.target(),
        state.completed());
  }

  private static OutgoingMessage message(Target target, String text) {
    return new OutgoingMessage(target, text, List.of(), null);
  }
}
