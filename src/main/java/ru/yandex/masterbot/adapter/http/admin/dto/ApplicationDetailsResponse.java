package ru.yandex.masterbot.adapter.http.admin.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.port.ApplicationDetailsQuery.Details;
import ru.yandex.masterbot.port.ApplicationDetailsQuery.Evaluation;

/** Полная карточка заявки для административного API. */
@Schema(description = "Полная информация о заявке")
public record ApplicationDetailsResponse(
    @Schema(description = "Уникальный идентификатор заявки") UUID id,
    @Schema(description = "Номер заявки", example = "10042") long number,
    @Schema(description = "Источник заявки", example = "LANDING") String source,
    @Schema(description = "Информация о заявителе") RequesterInfo requester,
    @Schema(description = "Поля брифа заявки") Brief brief,
    @Schema(description = "Исходные данные запроса") Map<String, Object> rawPayload,
    @Schema(description = "Текущий статус заявки", example = "IN_REVIEW") String status,
    @Schema(description = "История изменения статусов") List<StatusHistoryItem> statusHistory,
    @JsonInclude(JsonInclude.Include.ALWAYS)
        @Schema(description = "Результат последней оценки заявки", nullable = true)
        EvaluationDetails evaluation,
    @Schema(description = "Версия заявки для контроля конкурентных изменений") long version,
    @Schema(description = "Дата и время создания заявки") Instant createdAt,
    @Schema(description = "Дата и время последнего обновления заявки") Instant updatedAt) {

  /** Информация о пользователе, отправившем заявку. */
  @Schema(description = "Заявитель")
  public record RequesterInfo(
      @Schema(description = "Идентификатор пользователя", example = "123456") String userId,
      @Schema(description = "Логин заявителя", example = "ivanov") String login,
      @Schema(description = "Отображаемое имя заявителя", example = "Иван Иванов")
          String displayName,
      @Schema(description = "Идентификатор чата заявителя", example = "123456") String chatId) {}

  /** Основные поля брифа. */
  @Schema(description = "Данные брифа")
  public record Brief(
      @Schema(description = "Название проекта", example = "CRM для отдела продаж") String title,
      @Schema(description = "Организация-заказчик", example = "ООО Ромашка") String customer,
      @Schema(description = "Описание проекта") String description,
      @Schema(description = "Ожидаемый результат") String expectedResult,
      @Schema(description = "Технологический стек", example = "Java, Spring Boot") String stack,
      @Schema(description = "Сроки реализации", example = "3 месяца") String deadlines,
      @Schema(description = "Контакт заказчика", example = "manager@example.com")
          String customerContact) {}

  public static ApplicationDetailsResponse from(Details details) {
    var requester = details.requester();
    var stored = details.brief().answers();
    Map<String, Object> raw = details.rawPayload();
    var brief =
        new Brief(
            stored.get(BriefField.PROJECT_NAME),
            stored.get(BriefField.CUSTOMER_ORGANIZATION),
            stored.get(BriefField.PRODUCT_DESCRIPTION),
            stored.get(BriefField.EXPECTED_RESULT_MVP),
            stored.get(BriefField.TECH_STACK_REQUIREMENTS),
            stored.get(BriefField.DEADLINE_TEXT),
            stored.get(BriefField.CUSTOMER_CONTACT));
    return new ApplicationDetailsResponse(
        details.id(),
        details.number(),
        details.source(),
        requester == null
            ? null
            : new RequesterInfo(requester.userId(), null, requester.name(), requester.chatId()),
        brief,
        raw,
        details.status().name(),
        details.history().stream()
            .map(entry ->
                new StatusHistoryItem(
                    entry.from() == null ? null : entry.from().name(),
                    entry.to().name(),
                    entry.comment(),
                    entry.actor(),
                    entry.at()))
            .toList(),
        EvaluationDetails.from(details.evaluation()),
        details.version(),
        details.createdAt(),
        details.updatedAt());
  }

  /** Запись об одном изменении статуса заявки. */
  @Schema(description = "Элемент истории изменения статусов")
  public record StatusHistoryItem(
      @Schema(description = "Предыдущий статус", example = "NEW") String fromStatus,
      @Schema(description = "Новый статус", example = "IN_REVIEW") String toStatus,
      @Schema(description = "Комментарий к переходу") String comment,
      @Schema(description = "Актор, выполнивший переход", example = "manager") String actor,
      @Schema(description = "Дата и время изменения статуса") Instant createdAt) {}

  /** Последнее задание оценки и его результат. */
  @Schema(description = "Результат автоматической оценки")
  public record EvaluationDetails(
      @Schema(description = "Статус задания оценки", example = "COMPLETED") String status,
      @Schema(description = "Причина сбоя задания", nullable = true) String lastError,
      @Schema(description = "Рекомендация по заявке", example = "accept") String recommendation,
      @Schema(description = "Причины вынесенной рекомендации") List<String> reasons,
      @Schema(description = "Оценки отдельных задач") List<TaskDetails> taskEvaluations,
      @Schema(description = "Вопросы, требующие уточнения") List<String> questions,
      @Schema(description = "Черновик ответа заявителю") String draftResponse,
      @Schema(description = "Часть шагов оценки не выполнена") Boolean degraded,
      @Schema(description = "Версия оценщика", example = "0.1.0") String version,
      @Schema(description = "Количество входных токенов") long inputTokens,
      @Schema(description = "Количество выходных токенов") long outputTokens,
      @Schema(description = "Общее количество использованных токенов") long totalTokens) {

    static EvaluationDetails from(Evaluation evaluation) {
      if (evaluation == null) {
        return null;
      }
      return new EvaluationDetails(
          evaluation.status(),
          evaluation.lastError(),
          evaluation.recommendation(),
          evaluation.reasons(),
          evaluation.tasks().stream()
              .map(task -> new TaskDetails(task.task(), task.category(), task.reason()))
              .toList(),
          evaluation.questions(),
          evaluation.responseDraft(),
          evaluation.degraded(),
          evaluation.evaluatorVersion(),
          evaluation.promptTokens(),
          evaluation.completionTokens(),
          evaluation.promptTokens() + evaluation.completionTokens());
    }
  }

  /** Оценка отдельной задачи. */
  @Schema(description = "Оценка отдельной задачи")
  public record TaskDetails(
      @Schema(description = "Задача", example = "Каталог товаров") String task,
      @Schema(description = "Категория", example = "accept") String category,
      @Schema(description = "Обоснование") String reason) {}
}
