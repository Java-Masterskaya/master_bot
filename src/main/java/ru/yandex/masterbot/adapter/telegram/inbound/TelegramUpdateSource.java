package ru.yandex.masterbot.adapter.telegram.inbound;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramUpdate;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.port.UpdateSource;

/** Получает пачку Telegram, но не сохраняет и не подтверждает её курсор. */
public class TelegramUpdateSource implements UpdateSource {
  private final TelegramClient client;
  private final TelegramUpdateProcessor processor;

  public TelegramUpdateSource(TelegramClient client, TelegramUpdateProcessor processor) {
    this.client = client;
    this.processor = processor;
  }

  @Override
  public Batch fetch(String cursor) {
    Objects.requireNonNull(cursor, "курсор не должен быть null");
    Long offset = null;
    if (!cursor.isEmpty()) {
      if (!cursor.matches("[0-9]+")) {
        throw new IllegalArgumentException("Некорректный курсор Telegram");
      }
      offset = Long.valueOf(cursor);
    }
    List<TelegramUpdate> updates = client.getUpdates(offset);
    String nextCursor = cursor;
    if (!updates.isEmpty()) {
      long maxId = updates.stream().mapToLong(TelegramUpdate::updateId).max().orElseThrow();
      nextCursor = Long.toString(Math.addExact(maxId, 1));
    }
    List<IncomingEvent> events = new ArrayList<>();
    for (TelegramUpdate update : updates) {
      processor.process(update).ifPresent(events::add);
    }
    return new Batch(events, nextCursor);
  }
}
