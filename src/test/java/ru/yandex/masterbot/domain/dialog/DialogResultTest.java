package ru.yandex.masterbot.domain.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.domain.channel.Target;

class DialogResultTest {

  @Test
  void keepsItsOwnImmutableCopyOfOutgoingMessages() {
    DialogState state =
        new DialogState(
            BriefField.PROJECT_NAME,
            Map.of(),
            0,
            Instant.parse("2026-11-30T12:00:00Z"),
            new Target(Channel.TELEGRAM, "chat-1"),
            false);

    List<OutgoingMessage> messages = new ArrayList<>();
    messages.add(new OutgoingMessage(state.target(), "Привет!", List.of(), null));

    DialogResult result = new DialogResult(state, messages);
    messages.clear();

    assertEquals(1, result.outgoingMessages().size());
    assertEquals("Привет!", result.outgoingMessages().getFirst().text());
    assertThrows(UnsupportedOperationException.class, result.outgoingMessages()::clear);
  }

  @Test
  void rejectsNullArguments() {
    assertThrows(NullPointerException.class, () -> new DialogResult(null, List.of()));

    DialogState state =
        new DialogState(
            BriefField.PROJECT_NAME,
            Map.of(),
            0,
            Instant.parse("2026-11-30T12:00:00Z"),
            new Target(Channel.TELEGRAM, "chat-1"),
            false);

    assertThrows(NullPointerException.class, () -> new DialogResult(state, null));
  }
}
