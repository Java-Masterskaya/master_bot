package ru.yandex.masterbot.port;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Порт чтения административного списка заявок. */
public interface ApplicationListQuery {

  List<Item> find(Filter filter, Instant cursorCreatedAt, UUID cursorId, int fetchLimit);

  record Filter(
      String status,
      String source,
      String recommendation,
      Instant createdFrom,
      Instant createdTo,
      String query) {}

  record Item(
      UUID id,
      long number,
      String title,
      String source,
      String status,
      String requesterName,
      Instant createdAt) {}
}
