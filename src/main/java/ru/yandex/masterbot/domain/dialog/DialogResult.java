package ru.yandex.masterbot.domain.dialog;

import java.util.List;
import java.util.Objects;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;

/** Результат обработки входящего события диалога. */
public record DialogResult(DialogState newState, List<OutgoingMessage> outgoingMessages) {

  public DialogResult {
    Objects.requireNonNull(newState, "новое состояние не должно быть null");
    Objects.requireNonNull(outgoingMessages, "исходящие сообщения не должны быть null");
    outgoingMessages = List.copyOf(outgoingMessages);
  }
}
