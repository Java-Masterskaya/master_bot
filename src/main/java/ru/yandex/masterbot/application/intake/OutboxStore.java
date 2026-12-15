package ru.yandex.masterbot.application.intake;

import java.util.List;
import ru.yandex.masterbot.domain.channel.Button;

public interface OutboxStore {

  void save(String eventType, String channel, String recipient, String text, String idempotencyKey);

  void save(
      String eventType,
      String channel,
      String recipient,
      String text,
      List<List<Button>> buttons,
      String idempotencyKey);
}
