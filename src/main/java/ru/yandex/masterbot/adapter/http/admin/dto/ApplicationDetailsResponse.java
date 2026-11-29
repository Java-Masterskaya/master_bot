package ru.yandex.masterbot.adapter.http.admin.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ru.yandex.masterbot.port.ApplicationDetailsQuery.Details;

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
          String customerContact,
      String goal,
      String audience,
      String product,
      String requirements,
      String budget) {}

  public static ApplicationDetailsResponse from(Details details) {
    var requester = details.requester();
    var stored = details.brief();
    Map<String, Object> raw = details.rawPayload();
    var brief =
        new Brief(
            text(raw, "title"),
            text(raw, "customer"),
            stored.description() == null ? text(raw, "description") : stored.description(),
            text(raw, "expectedResult"),
            text(raw, "stack"),
            stored.deadline() == null ? text(raw, "deadlines") : stored.deadline(),
            text(raw, "customerContact"),
            stored.goal(),
            stored.audience(),
            stored.product(),
            stored.requirements(),
            stored.budget());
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
        null,
        details.version(),
        details.createdAt(),
        details.updatedAt());
  }

  private static String text(Map<String, Object> raw, String field) {
    return raw.get(field) instanceof String value ? value : null;
  }

  /** Запись об одном изменении статуса заявки. */
  @Schema(description = "Элемент истории изменения статусов")
  public record StatusHistoryItem(
      @Schema(description = "Предыдущий статус", example = "NEW") String fromStatus,
      @Schema(description = "Новый статус", example = "IN_REVIEW") String toStatus,
      @Schema(description = "Комментарий к переходу") String comment,
      @Schema(description = "Актор, выполнивший переход", example = "manager") String actor,
      @Schema(description = "Дата и время изменения статуса") Instant createdAt) {}

  /** Информация о результате оценки заявки. */
  @Schema(description = "Результат автоматической оценки")
  public record EvaluationDetails(
      @Schema(description = "Статус задания оценки", example = "COMPLETED") String status,
      @Schema(description = "Рекомендация по заявке", example = "ACCEPT") String recommendation,
      @Schema(description = "Причины вынесенной рекомендации") List<String> reasons,
      @Schema(description = "Оценки отдельных задач") Map<String, Object> taskEvaluations,
      @Schema(description = "Вопросы, требующие уточнения") List<String> questions,
      @Schema(description = "Черновик ответа заявителю") String draftResponse,
      @Schema(description = "Признак использования упрощённого режима оценки") Boolean degraded,
      @Schema(description = "Версия оценки") Long version,
      @Schema(description = "Количество входных токенов") Long inputTokens,
      @Schema(description = "Количество выходных токенов") Long outputTokens,
      @Schema(description = "Общее количество использованных токенов") Long totalTokens) {}
}
