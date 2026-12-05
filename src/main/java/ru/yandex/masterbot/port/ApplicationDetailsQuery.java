package ru.yandex.masterbot.port;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.requester.Requester;

/** Чтение полной карточки заявки. */
public interface ApplicationDetailsQuery {

  Optional<Details> findDetails(UUID id);

  /** Данные карточки, включая исходную форму и историю. */
  record Details(
      UUID id,
      long number,
      String source,
      Requester requester,
      Brief brief,
      Map<String, Object> rawPayload,
      ApplicationStatus status,
      List<HistoryEntry> history,
      long version,
      Instant createdAt,
      Instant updatedAt) {}

  /** Запись из истории статусов заявки. */
  record HistoryEntry(
      ApplicationStatus from, ApplicationStatus to, String comment, String actor, Instant at) {}
}
