package ru.yandex.masterbot.domain.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.Target;

class DialogStateTest {

  private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

  private static final Target TARGET = new Target(Channel.TELEGRAM, "chat-1");

  @Test
  void keepsItsOwnImmutableCopyOfAnswers() {
    Map<BriefField, String> answers = new EnumMap<>(BriefField.class);
    answers.put(BriefField.TITLE, "Отчёты");

    DialogState state = new DialogState(BriefField.CUSTOMER, answers, 1, NOW, TARGET, false);

    answers.clear();

    assertEquals(Map.of(BriefField.TITLE, "Отчёты"), state.answers());
    assertThrows(UnsupportedOperationException.class, state.answers()::clear);
  }

  @Test
  void rejectsNegativeDraftVersion() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new DialogState(BriefField.TITLE, Map.of(), -1, NOW, TARGET, false));
  }

  @Test
  void rejectsNullRequiredFields() {
    assertThrows(
        NullPointerException.class, () -> new DialogState(null, Map.of(), 0, NOW, TARGET, false));

    assertThrows(
        NullPointerException.class,
        () -> new DialogState(BriefField.TITLE, null, 0, NOW, TARGET, false));

    assertThrows(
        NullPointerException.class,
        () -> new DialogState(BriefField.TITLE, Map.of(), 0, null, TARGET, false));

    assertThrows(
        NullPointerException.class,
        () -> new DialogState(BriefField.TITLE, Map.of(), 0, NOW, null, false));
  }
}
