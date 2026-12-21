package ru.yandex.masterbot.domain.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import ru.yandex.masterbot.adapter.common.DefaultMessengerCapabilities;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.port.MessengerCapabilities;
import ru.yandex.masterbot.test.TestMessengerCapabilities;

class BriefDialogTest {

  private static final Instant START_TIME = Instant.parse("2026-11-30T12:00:00Z");
  private static final Instant NEXT_TIME = Instant.parse("2026-11-30T12:01:00Z");

  private static final MessengerCapabilities BUTTON_CAPABILITIES =
      new TestMessengerCapabilities(4096, true, false);
  private static final Target TARGET = new Target(Channel.TELEGRAM, "chat-1");

  private static final ChannelUserRef USER =
      new ChannelUserRef(Channel.TELEGRAM, "user-1", "chat-1", "User");

  private BriefDialog dialog;
  private DialogState initialState;

  @BeforeEach
  void setUp() {
    dialog = new BriefDialog();
    initialState = dialog.start(TARGET, START_TIME).newState();
  }

  @Test
  void startsDialogWithGreetingAndFirstQuestion() {
    DialogResult result = dialog.start(TARGET, START_TIME);

    assertEquals(BriefField.PROJECT_NAME, result.newState().currentField());
    assertEquals(0, result.newState().draftVersion());
    assertEquals(2, result.outgoingMessages().size());
    assertTrue(result.outgoingMessages().get(0).text().contains("Здравствуйте"));
    assertEquals(BriefField.PROJECT_NAME.question(), result.outgoingMessages().get(1).text());
  }

  @Test
  void asksAllSevenQuestionsInOrder() {
    List<String> answers =
        List.of(
            "Отчёты",
            "Команда",
            "Сервис для сбора и анализа отчётов по проектам.",
            "Панель с отчётами",
            "Java, Spring Boot",
            "Один месяц",
            "user@example.org");

    DialogState state = initialState;

    for (int i = 0; i < BriefField.values().length; i++) {
      DialogResult result =
          dialog.handle(state, text(answers.get(i)), NEXT_TIME, BUTTON_CAPABILITIES);

      assertEquals(i + 1, result.newState().draftVersion());
      assertEquals(answers.get(i), result.newState().answers().get(BriefField.values()[i]));

      if (i < BriefField.values().length - 1) {
        assertEquals(BriefField.values()[i + 1], result.newState().currentField());
        assertFalse(result.newState().completed());
        assertEquals(
            BriefField.values()[i + 1].question(), result.outgoingMessages().getFirst().text());
      } else {
        assertEquals(DialogPhase.REVIEW, result.newState().phase());
        assertFalse(result.newState().completed());
        assertEquals(BriefField.values().length, result.newState().answers().size());

        assertTrue(
            result.outgoingMessages().stream()
                .anyMatch(message -> message.text().contains("Сводка брифа")));

        assertFalse(result.outgoingMessages().isEmpty());
        assertFalse(result.outgoingMessages().getLast().buttons().isEmpty());
      }
      state = result.newState();
    }
  }

  @ParameterizedTest
  @MethodSource("invalidAnswers")
  void invalidAnswerRepeatsCurrentQuestionAndUpdatesActivity(BriefField field, String answer) {

    DialogState state = new DialogState(field, java.util.Map.of(), 0, START_TIME, TARGET, false);

    DialogResult result = dialog.handle(state, text(answer), NEXT_TIME, BUTTON_CAPABILITIES);

    assertEquals(field, result.newState().currentField());
    assertEquals(state.answers(), result.newState().answers());
    assertEquals(0, result.newState().draftVersion());
    assertEquals(NEXT_TIME, result.newState().lastActivityAt());

    String response = result.outgoingMessages().getFirst().text();

    assertTrue(response.contains(field.errorHint()));
    assertTrue(response.contains(field.question()));
  }

  @Test
  void rejectsButtonFromOldDraftVersion() {
    DialogState state = filledState(BUTTON_CAPABILITIES);

    IncomingEvent.ButtonPress oldButton = button("submit", "v6");

    DialogResult result = dialog.handle(state, oldButton, NEXT_TIME, BUTTON_CAPABILITIES);

    assertEquals(DialogPhase.REVIEW, result.newState().phase());
    assertEquals(state.draftVersion(), result.newState().draftVersion());
    assertTrue(result.outgoingMessages().getFirst().text().contains("неактуален"));
    assertTrue(result.intent().isEmpty());
  }

  @Test
  void supportsNumericActionsWhenButtonsAreUnavailable() {
    DefaultMessengerCapabilities capabilities =
        new DefaultMessengerCapabilities(4096, false, false);
    DialogState state = filledState(capabilities);

    assertTrue(state.phase() == DialogPhase.REVIEW);

    DialogResult review = dialog.handle(state, text("2"), NEXT_TIME, capabilities);

    assertEquals(DialogPhase.SELECTING_FIELD, review.newState().phase());
    assertTrue(review.outgoingMessages().getFirst().buttons().isEmpty());

    DialogResult editing = dialog.handle(review.newState(), text("3"), NEXT_TIME, capabilities);

    assertEquals(DialogPhase.EDITING, editing.newState().phase());
    assertEquals(BriefField.PRODUCT_DESCRIPTION, editing.newState().currentField());

    DialogResult updated =
        dialog.handle(
            editing.newState(),
            text("Сервис для анализа и хранения проектных отчётов."),
            NEXT_TIME,
            capabilities);

    assertEquals(DialogPhase.REVIEW, updated.newState().phase());
    assertEquals(8, updated.newState().draftVersion());
    assertTrue(
        updated.outgoingMessages().stream()
            .anyMatch(message -> message.text().contains("Сводка брифа")));
    assertTrue(updated.outgoingMessages().getLast().text().contains("1 — отправить"));
  }

  @Test
  void splitsLongSummaryWithoutExceedingMessageLimit() {
    DefaultMessengerCapabilities capabilities = new DefaultMessengerCapabilities(100, true, false);

    DialogResult summary = filledResult(capabilities);

    assertEquals(DialogPhase.REVIEW, summary.newState().phase());
    assertTrue(summary.outgoingMessages().size() > 1);

    for (var message : summary.outgoingMessages()) {
      int length = message.text().codePointCount(0, message.text().length());
      assertTrue(length <= capabilities.maxTextLength(), "Сообщение превышает лимит: " + length);
    }

    assertFalse(summary.outgoingMessages().getLast().buttons().isEmpty());
  }

  @Test
  void splitsOversizedFieldByUnicodeCodePoints() {
    DefaultMessengerCapabilities capabilities = new DefaultMessengerCapabilities(100, true, false);
    String longAnswer = "😀".repeat(3000);

    List<String> answers =
        List.of(
            "Отчёты",
            "Команда",
            "Сервис для сбора и анализа отчётов по проектам.",
            "Панель с отчётами",
            longAnswer,
            "Один месяц",
            "user@example.org");

    DialogState state = initialState;
    DialogResult result = null;

    for (String answer : answers) {
      result = dialog.handle(state, text(answer), NEXT_TIME, capabilities);
      state = result.newState();
    }

    assertNotNull(result);
    assertEquals(DialogPhase.REVIEW, result.newState().phase());
    assertTrue(result.outgoingMessages().size() > 1);

    for (var message : result.outgoingMessages()) {
      int length = message.text().codePointCount(0, message.text().length());
      assertTrue(length <= capabilities.maxTextLength());
    }

    String combinedText =
        String.join("", result.outgoingMessages().stream().map(message -> message.text()).toList());

    assertTrue(combinedText.contains(longAnswer));
    assertFalse(result.outgoingMessages().getLast().buttons().isEmpty());
  }

  @Test
  void editsSelectedFieldAndReturnsToReview() {
    DialogState state = filledState(BUTTON_CAPABILITIES);

    DialogResult selection =
        dialog.handle(state, button("edit", "v7"), NEXT_TIME, BUTTON_CAPABILITIES);

    assertEquals(DialogPhase.SELECTING_FIELD, selection.newState().phase());

    DialogResult editing =
        dialog.handle(
            selection.newState(), button("edit_field", "v7:2"), NEXT_TIME, BUTTON_CAPABILITIES);

    assertEquals(DialogPhase.EDITING, editing.newState().phase());
    assertEquals(BriefField.PRODUCT_DESCRIPTION, editing.newState().currentField());

    String correctedAnswer = "Платформа для сбора, хранения и анализа отчётов.";

    DialogResult updated =
        dialog.handle(editing.newState(), text(correctedAnswer), NEXT_TIME, BUTTON_CAPABILITIES);

    assertEquals(DialogPhase.REVIEW, updated.newState().phase());
    assertEquals(8, updated.newState().draftVersion());
    assertEquals(correctedAnswer, updated.newState().answers().get(BriefField.PRODUCT_DESCRIPTION));
    assertTrue(
        updated.outgoingMessages().stream()
            .anyMatch(message -> message.text().contains("Сводка брифа")));
    assertFalse(updated.outgoingMessages().getLast().buttons().isEmpty());
  }

  @Test
  void rejectsNegativeFieldIndexInButtonPayload() {
    DialogState state = filledState(BUTTON_CAPABILITIES);

    DialogResult selection =
        dialog.handle(state, button("edit", "v7"), NEXT_TIME, BUTTON_CAPABILITIES);

    DialogResult result =
        dialog.handle(
            selection.newState(), button("edit_field", "v7:-1"), NEXT_TIME, BUTTON_CAPABILITIES);

    assertEquals(DialogPhase.SELECTING_FIELD, result.newState().phase());
    assertTrue(result.outgoingMessages().getFirst().text().contains("Введите номер поля"));
  }

  @Test
  void submitReturnsIntentWithoutReplacingNotification() {
    DialogResult result =
        dialog.handle(
            filledState(BUTTON_CAPABILITIES),
            button("submit", "v7"),
            NEXT_TIME,
            BUTTON_CAPABILITIES);
    assertTrue(result.intent().isPresent());
    assertTrue(result.outgoingMessages().isEmpty());
    assertEquals(DialogPhase.SUBMITTED, result.newState().phase());
  }

  private static Stream<Arguments> invalidAnswers() {
    return Stream.of(
        Arguments.of(BriefField.PROJECT_NAME, "ab"),
        Arguments.of(BriefField.CUSTOMER_ORGANIZATION, "a"),
        Arguments.of(BriefField.PRODUCT_DESCRIPTION, "Слишком короткий текст"),
        Arguments.of(BriefField.EXPECTED_RESULT_MVP, "Мало"),
        Arguments.of(BriefField.CUSTOMER_CONTACT, "   "));
  }

  @Test
  void unsupportedEventAsksForTextAndUpdatesActivity() {
    IncomingEvent unsupported =
        new IncomingEvent.Unsupported(Channel.TELEGRAM, "update-2", USER, "sticker");

    DialogResult result = dialog.handle(initialState, unsupported, NEXT_TIME, BUTTON_CAPABILITIES);

    assertEquals(BriefField.PROJECT_NAME, result.newState().currentField());
    assertEquals(initialState.answers(), result.newState().answers());
    assertEquals(initialState.draftVersion(), result.newState().draftVersion());
    assertEquals(NEXT_TIME, result.newState().lastActivityAt());

    assertTrue(result.outgoingMessages().getFirst().text().contains("текстовый ответ"));
    assertTrue(
        result.outgoingMessages().getFirst().text().contains(BriefField.PROJECT_NAME.question()));
  }

  @Test
  void ignoresEventsFromAnotherChat() {
    ChannelUserRef anotherUser =
        new ChannelUserRef(Channel.TELEGRAM, "user-2", "another-chat", "Another");

    IncomingEvent event =
        new IncomingEvent.Text(Channel.TELEGRAM, "update-3", anotherUser, "Отчёты");

    DialogResult result = dialog.handle(initialState, event, NEXT_TIME, BUTTON_CAPABILITIES);

    assertEquals(initialState, result.newState());
    assertTrue(result.outgoingMessages().isEmpty());
  }

  @Test
  void doesNotAcceptAnswersAfterCompletion() {
    DialogState state = initialState;

    for (String answer :
        List.of(
            "Отчёты",
            "Команда",
            "Сервис для сбора и анализа отчётов по проектам.",
            "Панель с отчётами",
            "Java",
            "Один месяц",
            "user@example.org")) {
      state = dialog.handle(state, text(answer), NEXT_TIME, BUTTON_CAPABILITIES).newState();
    }

    DialogResult result =
        dialog.handle(state, text("Лишний ответ"), NEXT_TIME, BUTTON_CAPABILITIES);

    assertEquals(state, result.newState());
    assertEquals(BriefField.values().length, result.newState().answers().size());
  }

  @ParameterizedTest
  @MethodSource("freeTextFields")
  void acceptsFreeTextForStackAndDeadlines(BriefField field) {
    DialogState state = new DialogState(field, java.util.Map.of(), 0, START_TIME, TARGET, false);

    String answer = "Свободный текст";
    DialogResult result = dialog.handle(state, text(answer), NEXT_TIME, BUTTON_CAPABILITIES);

    assertEquals(answer, result.newState().answers().get(field));
    assertEquals(1, result.newState().draftVersion());
    assertNotNull(result.newState().lastActivityAt());
  }

  private static Stream<Arguments> freeTextFields() {
    return Stream.of(
        Arguments.of(BriefField.TECH_STACK_REQUIREMENTS), Arguments.of(BriefField.DEADLINE_TEXT));
  }

  private static IncomingEvent.Text text(String value) {
    return new IncomingEvent.Text(Channel.TELEGRAM, "update-1", USER, value);
  }

  private DialogState filledState(MessengerCapabilities capabilities) {
    return filledResult(capabilities).newState();
  }

  private static IncomingEvent.ButtonPress button(String actionId, String payload) {
    return new IncomingEvent.ButtonPress(
        Channel.TELEGRAM, "button-update", USER, actionId, payload);
  }

  private DialogResult filledResult(MessengerCapabilities capabilities) {
    List<String> answers =
        List.of(
            "Отчёты",
            "Команда",
            "Сервис для сбора и анализа отчётов по проектам.",
            "Панель с отчётами",
            "Java, Spring Boot",
            "Один месяц",
            "user@example.org");

    DialogState state = initialState;
    DialogResult result = null;

    for (String answer : answers) {
      result = dialog.handle(state, text(answer), NEXT_TIME, capabilities);
      state = result.newState();
    }

    return result;
  }
}
