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
      Evaluation evaluation,
      long version,
      Instant createdAt,
      Instant updatedAt) {}

  /** Последнее задание оценки; поля результата пусты, пока его нет. */
  record Evaluation(
      String status,
      String lastError,
      String recommendation,
      List<String> reasons,
      List<TaskEvaluation> tasks,
      List<String> questions,
      String responseDraft,
      Boolean degraded,
      String evaluatorVersion,
      long promptTokens,
      long completionTokens) {}

  /** Оценка отдельной задачи из брифа. */
  record TaskEvaluation(String task, String category, String reason) {}

  /** Запись из истории статусов заявки. */
  record HistoryEntry(
      ApplicationStatus from, ApplicationStatus to, String comment, String actor, Instant at) {}
}
