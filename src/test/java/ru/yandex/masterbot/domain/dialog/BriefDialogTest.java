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
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.domain.channel.Target;

class BriefDialogTest {

  private static final Instant START_TIME = Instant.parse("2026-11-30T12:00:00Z");
  private static final Instant NEXT_TIME = Instant.parse("2026-11-30T12:01:00Z");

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
      DialogResult result = dialog.handle(state, text(answers.get(i)), NEXT_TIME);

      assertEquals(i + 1, result.newState().draftVersion());
      assertEquals(answers.get(i), result.newState().answers().get(BriefField.values()[i]));

      if (i < BriefField.values().length - 1) {
        assertEquals(BriefField.values()[i + 1], result.newState().currentField());
        assertFalse(result.newState().completed());
        assertEquals(
            BriefField.values()[i + 1].question(), result.outgoingMessages().getFirst().text());
      } else {
        assertTrue(result.newState().completed());
        assertEquals(BriefField.values().length, result.newState().answers().size());
        assertTrue(result.outgoingMessages().getFirst().text().contains("Бриф заполнен"));
      }

      assertEquals(NEXT_TIME, result.newState().lastActivityAt());
      state = result.newState();
    }
  }

  @ParameterizedTest
  @MethodSource("invalidAnswers")
  void invalidAnswerRepeatsCurrentQuestionAndUpdatesActivity(BriefField field, String answer) {

    DialogState state = new DialogState(field, java.util.Map.of(), 0, START_TIME, TARGET, false);

    DialogResult result = dialog.handle(state, text(answer), NEXT_TIME);

    assertEquals(field, result.newState().currentField());
    assertEquals(state.answers(), result.newState().answers());
    assertEquals(0, result.newState().draftVersion());
    assertEquals(NEXT_TIME, result.newState().lastActivityAt());

    String response = result.outgoingMessages().getFirst().text();

    assertTrue(response.contains(field.errorHint()));
    assertTrue(response.contains(field.question()));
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

    DialogResult result = dialog.handle(initialState, unsupported, NEXT_TIME);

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

    DialogResult result = dialog.handle(initialState, event, NEXT_TIME);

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
      state = dialog.handle(state, text(answer), NEXT_TIME).newState();
    }

    DialogResult result = dialog.handle(state, text("Лишний ответ"), NEXT_TIME);

    assertEquals(state, result.newState());
    assertEquals(BriefField.values().length, result.newState().answers().size());
  }

  @ParameterizedTest
  @MethodSource("freeTextFields")
  void acceptsFreeTextForStackAndDeadlines(BriefField field) {
    DialogState state = new DialogState(field, java.util.Map.of(), 0, START_TIME, TARGET, false);

    String answer = "Свободный текст";
    DialogResult result = dialog.handle(state, text(answer), NEXT_TIME);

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
}
