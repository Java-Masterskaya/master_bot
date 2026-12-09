package ru.yandex.masterbot.domain.dialog;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.channel.Button;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.domain.channel.Target;

/** Чистая логика диалога заполнения и подтверждения брифа. */
public class BriefDialog {

  private static final String GREETING =
      """
      Здравствуйте! Давайте заполним бриф проекта.

          Ваши ответы будут обрабатываться автоматически,
          в том числе с использованием технологий искусственного интеллекта.\
      """;
  private static final String UNSUPPORTED_MESSAGE =
      "Пожалуйста, отправьте текстовый ответ. Файлы и стикеры пока не поддерживаются.";
  private static final String STALE_DRAFT_MESSAGE = "Черновик неактуален.";
  private static final String COMPLETED_MESSAGE = "Диалог уже завершён.";

  private static final String SUBMIT_ACTION = "submit";
  private static final String EDIT_ACTION = "edit";
  private static final String CANCEL_ACTION = "cancel";
  private static final String EDIT_FIELD_ACTION = "edit_field";

  private static final MessengerCapabilities DEFAULT_CAPABILITIES =
      new MessengerCapabilities(4096, true);

  public DialogResult start(Target target, Instant now) {
    Objects.requireNonNull(target, "адресат не должен быть null");
    Objects.requireNonNull(now, "время не должно быть null");

    DialogState state =
        new DialogState(BriefField.PROJECT_NAME, Map.of(), 0, now, target, DialogPhase.ASKING);

    return new DialogResult(
        state,
        List.of(message(target, GREETING), message(target, BriefField.PROJECT_NAME.question())));
  }

  /**
   * Восстанавливает диалог после команды продолжения.
   *
   * <p>Повторно показывает текущий вопрос, сводку или выбор поля в зависимости от фазы диалога.
   */
  public DialogResult resume(DialogState state, Instant now, MessengerCapabilities capabilities) {

    Objects.requireNonNull(state, "состояние не должно быть null");
    Objects.requireNonNull(now, "время не должно быть null");
    Objects.requireNonNull(capabilities, "возможности мессенджера не должны быть null");

    DialogState activeState = withActivity(state, now);

    return switch (activeState.phase()) {
      case ASKING, EDITING ->
          new DialogResult(
              activeState,
              List.of(message(activeState.target(), activeState.currentField().question())));
      case REVIEW -> buildSummary(activeState, capabilities);
      case SELECTING_FIELD -> showFieldSelection(activeState, now, capabilities);
      case SUBMITTED, CANCELLED ->
          new DialogResult(activeState, List.of(message(activeState.target(), COMPLETED_MESSAGE)));
    };
  }

  /**
   * Совместимый вариант обработки с возможностями по умолчанию.
   *
   * @deprecated Передавайте возможности мессенджера явно.
   */
  @Deprecated(forRemoval = false)
  public DialogResult handle(DialogState state, IncomingEvent event, Instant now) {
    return handle(state, event, now, DEFAULT_CAPABILITIES);
  }

  public DialogResult handle(
      DialogState state, IncomingEvent event, Instant now, MessengerCapabilities capabilities) {

    Objects.requireNonNull(state, "состояние не должно быть null");
    Objects.requireNonNull(event, "событие не должно быть null");
    Objects.requireNonNull(now, "время не должно быть null");
    Objects.requireNonNull(capabilities, "возможности мессенджера не должны быть null");

    if (!state.target().channel().equals(event.channel())
        || !state.target().chatId().equals(event.from().chatId())) {
      return result(state);
    }

    if (state.completed()) {
      return new DialogResult(state, List.of(message(state.target(), COMPLETED_MESSAGE)));
    }

    if (event instanceof IncomingEvent.ButtonPress buttonPress) {
      return handleButtonPress(state, buttonPress, now, capabilities);
    }

    DialogState activeState = withActivity(state, now);

    if (event instanceof IncomingEvent.Unsupported) {
      return handleUnsupported(activeState, capabilities);
    }

    if (!(event instanceof IncomingEvent.Text text)) {
      return result(activeState);
    }

    String value = text.text().trim();

    return switch (activeState.phase()) {
      case ASKING, EDITING -> handleAnswer(activeState, value, now, capabilities);
      case REVIEW -> handleReviewText(activeState, value, now, capabilities);
      case SELECTING_FIELD -> handleFieldSelectionText(activeState, value, now, capabilities);
      case SUBMITTED, CANCELLED -> result(activeState);
    };
  }

  private DialogResult handleAnswer(
      DialogState state, String answer, Instant now, MessengerCapabilities capabilities) {

    BriefField field = state.currentField();

    if (!field.isValid(answer)) {
      String errorMessage = field.errorHint() + "\n" + field.question();
      return new DialogResult(state, List.of(message(state.target(), errorMessage)));
    }

    Map<BriefField, String> answers = new EnumMap<>(BriefField.class);
    answers.putAll(state.answers());
    answers.put(field, answer);

    long nextVersion = state.draftVersion() + 1;

    if (state.phase() == DialogPhase.EDITING) {
      DialogState reviewState =
          new DialogState(field, answers, nextVersion, now, state.target(), DialogPhase.REVIEW);
      return buildSummary(reviewState, capabilities);
    }

    BriefField[] fields = BriefField.values();
    int nextIndex = field.ordinal() + 1;

    if (nextIndex == fields.length) {
      DialogState reviewState =
          new DialogState(field, answers, nextVersion, now, state.target(), DialogPhase.REVIEW);
      return buildSummary(reviewState, capabilities);
    }

    BriefField nextField = fields[nextIndex];
    DialogState nextState =
        new DialogState(nextField, answers, nextVersion, now, state.target(), DialogPhase.ASKING);

    return new DialogResult(nextState, List.of(message(state.target(), nextField.question())));
  }

  private DialogResult handleReviewText(
      DialogState state, String value, Instant now, MessengerCapabilities capabilities) {

    return switch (value) {
      case "1" -> submit(state, now);
      case "2" -> showFieldSelection(state, now, capabilities);
      case "3" -> cancel(state, now);
      default ->
          new DialogResult(state, List.of(message(state.target(), reviewPrompt(capabilities))));
    };
  }

  private DialogResult handleFieldSelectionText(
      DialogState state, String value, Instant now, MessengerCapabilities capabilities) {

    try {
      int fieldNumber = Integer.parseInt(value);
      if (fieldNumber < 1 || fieldNumber > BriefField.values().length) {
        return new DialogResult(
            state, List.of(message(state.target(), fieldSelectionPrompt(capabilities))));
      }

      return selectField(state, BriefField.values()[fieldNumber - 1], now);
    } catch (NumberFormatException exception) {
      return new DialogResult(
          state, List.of(message(state.target(), fieldSelectionPrompt(capabilities))));
    }
  }

  private DialogResult handleButtonPress(
      DialogState state,
      IncomingEvent.ButtonPress event,
      Instant now,
      MessengerCapabilities capabilities) {

    Optional<Long> payloadVersion = parsePayloadVersion(event.payload());

    if (payloadVersion.isEmpty()) {
      return new DialogResult(
          state, List.of(message(state.target(), "Не удалось распознать действие.")));
    }

    if (payloadVersion.get() != state.draftVersion()) {
      return new DialogResult(state, List.of(message(state.target(), STALE_DRAFT_MESSAGE)));
    }

    if (state.phase() == DialogPhase.REVIEW) {
      return switch (event.actionId()) {
        case SUBMIT_ACTION -> submit(state, now);
        case EDIT_ACTION -> showFieldSelection(state, now, capabilities);
        case CANCEL_ACTION -> cancel(state, now);
        default ->
            new DialogResult(state, List.of(message(state.target(), reviewPrompt(capabilities))));
      };
    }

    if (state.phase() == DialogPhase.SELECTING_FIELD
        && EDIT_FIELD_ACTION.equals(event.actionId())) {
      Optional<Integer> fieldIndex = parsePayloadFieldIndex(event.payload());

      if (fieldIndex.isEmpty()
          || fieldIndex.get() < 0
          || fieldIndex.get() >= BriefField.values().length) {
        return new DialogResult(
            state, List.of(message(state.target(), fieldSelectionPrompt(capabilities))));
      }

      return selectField(state, BriefField.values()[fieldIndex.get()], now);
    }

    return result(state);
  }

  private DialogResult handleUnsupported(DialogState state, MessengerCapabilities capabilities) {

    return switch (state.phase()) {
      case ASKING, EDITING ->
          new DialogResult(
              state,
              List.of(
                  message(
                      state.target(),
                      UNSUPPORTED_MESSAGE + "\n" + state.currentField().question())));
      case REVIEW ->
          new DialogResult(state, List.of(message(state.target(), reviewPrompt(capabilities))));
      case SELECTING_FIELD ->
          new DialogResult(
              state, List.of(message(state.target(), fieldSelectionPrompt(capabilities))));
      case SUBMITTED, CANCELLED -> result(state);
    };
  }

  private DialogResult showFieldSelection(
      DialogState state, Instant now, MessengerCapabilities capabilities) {

    DialogState selectingState =
        new DialogState(
            state.currentField(),
            state.answers(),
            state.draftVersion(),
            now,
            state.target(),
            DialogPhase.SELECTING_FIELD);

    return new DialogResult(
        selectingState, List.of(fieldSelectionMessage(selectingState, capabilities)));
  }

  private DialogResult selectField(DialogState state, BriefField field, Instant now) {
    DialogState editingState =
        new DialogState(
            field, state.answers(), state.draftVersion(), now, state.target(), DialogPhase.EDITING);

    return new DialogResult(
        editingState, List.of(message(state.target(), "Исправим ответ.\n" + field.question())));
  }

  private DialogResult submit(DialogState state, Instant now) {
    Brief brief = new Brief(state.answers());

    DialogState submittedState =
        new DialogState(
            state.currentField(),
            state.answers(),
            state.draftVersion(),
            now,
            state.target(),
            DialogPhase.SUBMITTED);

    return new DialogResult(
        submittedState,
        List.of(message(state.target(), "Спасибо! Бриф отправлен.")),
        Optional.of(new SubmitApplication(brief)));
  }

  private DialogResult cancel(DialogState state, Instant now) {
    DialogState cancelledState =
        new DialogState(
            state.currentField(),
            state.answers(),
            state.draftVersion(),
            now,
            state.target(),
            DialogPhase.CANCELLED);

    return new DialogResult(
        cancelledState, List.of(message(state.target(), "Заполнение брифа отменено.")));
  }

  private DialogResult buildSummary(DialogState state, MessengerCapabilities capabilities) {

    List<OutgoingMessage> messages = splitSummary(state, capabilities.maxTextLength());

    if (capabilities.supportsButtons()) {
      List<List<Button>> buttons = reviewButtons(state.draftVersion());
      int lastIndex = messages.size() - 1;
      OutgoingMessage lastMessage = messages.get(lastIndex);

      messages.set(
          lastIndex,
          new OutgoingMessage(
              lastMessage.target(), lastMessage.text(), buttons, lastMessage.idempotencyKey()));
    } else {
      messages.add(message(state.target(), reviewPrompt(capabilities)));
    }

    return new DialogResult(state, messages);
  }

  private List<OutgoingMessage> splitSummary(DialogState state, int maxTextLength) {
    List<OutgoingMessage> messages = new ArrayList<>();
    StringBuilder currentChunk = new StringBuilder();

    appendTextInChunks(messages, currentChunk, "Сводка брифа:\n\n", state.target(), maxTextLength);

    for (BriefField field : BriefField.values()) {
      String fieldBlock = summaryField(field, state.answers().get(field));
      int fieldLength = codePointLength(fieldBlock);
      int currentLength = codePointLength(currentChunk.toString());
      String separator = currentChunk.isEmpty() ? "" : "\n\n";

      if (fieldLength > maxTextLength) {
        addChunk(messages, currentChunk, state.target());
        appendTextInChunks(messages, currentChunk, fieldBlock, state.target(), maxTextLength);
        continue;
      }

      if (currentLength + codePointLength(separator) + fieldLength > maxTextLength) {
        addChunk(messages, currentChunk, state.target());
        currentChunk.append(fieldBlock);
      } else {
        currentChunk.append(separator).append(fieldBlock);
      }
    }

    addChunk(messages, currentChunk, state.target());
    return messages;
  }

  private void appendTextInChunks(
      List<OutgoingMessage> messages,
      StringBuilder currentChunk,
      String text,
      Target target,
      int maxTextLength) {

    int offset = 0;

    while (offset < text.length()) {
      int currentLength = codePointLength(currentChunk.toString());
      int available = maxTextLength - currentLength;

      if (available == 0) {
        addChunk(messages, currentChunk, target);
        continue;
      }

      int remaining = codePointLength(text.substring(offset));
      int count = Math.min(available, remaining);
      int end = text.offsetByCodePoints(offset, count);

      currentChunk.append(text, offset, end);
      offset = end;

      if (offset < text.length()) {
        addChunk(messages, currentChunk, target);
      }
    }
  }

  private void addChunk(List<OutgoingMessage> messages, StringBuilder currentChunk, Target target) {
    if (!currentChunk.isEmpty()) {
      messages.add(message(target, currentChunk.toString()));
      currentChunk.setLength(0);
    }
  }

  private int codePointLength(String value) {
    return value.codePointCount(0, value.length());
  }

  private OutgoingMessage fieldSelectionMessage(
      DialogState state, MessengerCapabilities capabilities) {

    if (!capabilities.supportsButtons()) {
      return message(state.target(), fieldSelectionPrompt(capabilities));
    }

    List<List<Button>> rows = new ArrayList<>();
    BriefField[] fields = BriefField.values();

    for (int i = 0; i < fields.length; i++) {
      BriefField field = fields[i];
      rows.add(
          List.of(
              new Button(
                  EDIT_FIELD_ACTION,
                  (i + 1) + " — " + fieldLabel(field),
                  payload(state.draftVersion(), i))));
    }

    return new OutgoingMessage(state.target(), "Какое поле исправить?", rows, null);
  }

  private List<List<Button>> reviewButtons(long version) {
    return List.of(
        List.of(
            new Button(SUBMIT_ACTION, "Отправить", payload(version)),
            new Button(EDIT_ACTION, "Исправить", payload(version)),
            new Button(CANCEL_ACTION, "Отмена", payload(version))));
  }

  private String reviewPrompt(MessengerCapabilities capabilities) {
    return "Выберите действие:\n1 — отправить, 2 — исправить, 3 — отмена";
  }

  private String fieldSelectionPrompt(MessengerCapabilities capabilities) {
    StringBuilder prompt = new StringBuilder("Введите номер поля для исправления:");

    BriefField[] fields = BriefField.values();
    for (int i = 0; i < fields.length; i++) {
      prompt.append("\n").append(i + 1).append(" — ").append(fieldLabel(fields[i]));
    }

    return prompt.toString();
  }

  private static String summaryField(BriefField field, String answer) {
    return fieldLabel(field) + ":\n" + answer;
  }

  private static String fieldLabel(BriefField field) {
    return switch (field) {
      case PROJECT_NAME -> "Название проекта";
      case CUSTOMER_ORGANIZATION -> "Заказчик";
      case PRODUCT_DESCRIPTION -> "Описание проекта";
      case EXPECTED_RESULT_MVP -> "Ожидаемый результат";
      case TECH_STACK_REQUIREMENTS -> "Технологический стек и ограничения";
      case DEADLINE_TEXT -> "Сроки";
      case CUSTOMER_CONTACT -> "Контакт заказчика";
    };
  }

  private static Optional<Long> parsePayloadVersion(String payload) {
    try {
      String[] parts = payload.split(":", -1);
      String versionPart = parts[0];

      if (!versionPart.startsWith("v")) {
        return Optional.empty();
      }

      return Optional.of(Long.parseLong(versionPart.substring(1)));
    } catch (NumberFormatException | IndexOutOfBoundsException exception) {
      return Optional.empty();
    }
  }

  private static Optional<Integer> parsePayloadFieldIndex(String payload) {
    try {
      String[] parts = payload.split(":", -1);
      if (parts.length != 2) {
        return Optional.empty();
      }
      return Optional.of(Integer.parseInt(parts[1]));
    } catch (NumberFormatException exception) {
      return Optional.empty();
    }
  }

  private static String payload(long version) {
    return "v" + version;
  }

  private static String payload(long version, int fieldIndex) {
    return "v" + version + ":" + fieldIndex;
  }

  private static DialogState withActivity(DialogState state, Instant now) {
    return new DialogState(
        state.currentField(),
        state.answers(),
        state.draftVersion(),
        now,
        state.target(),
        state.phase());
  }

  private static DialogResult result(DialogState state) {
    return new DialogResult(state, List.of());
  }

  private static OutgoingMessage message(Target target, String text) {
    return new OutgoingMessage(target, text, List.of(), null);
  }
}
