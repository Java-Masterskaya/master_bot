package ru.yandex.masterbot.adapter.http.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import ru.yandex.masterbot.adapter.http.admin.dto.ApplicationDetailsResponse;
import ru.yandex.masterbot.adapter.http.admin.dto.ApplicationListItemResponse;
import ru.yandex.masterbot.adapter.http.admin.dto.ApplicationListResponse;
import ru.yandex.masterbot.adapter.http.admin.dto.TransitionRequest;
import ru.yandex.masterbot.adapter.http.admin.dto.TransitionResponse;
import ru.yandex.masterbot.application.admin.ApplicationListService;
import ru.yandex.masterbot.application.application.ApplicationService;
import ru.yandex.masterbot.application.evaluation.EvaluationApplicationService;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.port.ApplicationDetailsQuery;

/** HTTP-контроллер административных операций с заявками. */
@RestController
@RequestMapping("/api/v1/applications")
@Tag(name = "Applications", description = "Управление заявками")
public class ApplicationController {

  private final ApplicationService applicationService;

  private final ApplicationDetailsQuery applicationDetails;
  private final ApplicationListService applicationListService;
  private final EvaluationApplicationService evaluationApplicationService;

  public ApplicationController(
      ApplicationService applicationService,
      ApplicationDetailsQuery applicationDetails,
      ApplicationListService applicationListService,
      EvaluationApplicationService evaluationApplicationService) {
    this.applicationService = applicationService;
    this.applicationDetails = applicationDetails;
    this.applicationListService = applicationListService;
    this.evaluationApplicationService = evaluationApplicationService;
  }

  @GetMapping("/{id}")
  @Operation(
      summary = "Получить карточку заявки",
      description =
          "Возвращает полную информацию о заявке, включая поля брифа, "
              + "заявителя, историю статусов и результат оценки.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Карточка заявки получена",
        content = @Content(schema = @Schema(implementation = ApplicationDetailsResponse.class))),
    @ApiResponse(
        responseCode = "401",
        description = "Отсутствует или неверный токен администратора",
        content = @Content),
    @ApiResponse(
        responseCode = "404",
        description = "Заявка не найдена",
        content =
            @Content(
                mediaType = "application/problem+json",
                schema = @Schema(implementation = ProblemDetail.class)))
  })
  public ResponseEntity<?> getApplication(
      @Parameter(description = "UUID заявки", in = ParameterIn.PATH) @PathVariable UUID id) {
    return applicationDetails
        .findDetails(id)
        .<ResponseEntity<?>>map(
            details -> ResponseEntity.ok(ApplicationDetailsResponse.from(details)))
        .orElseGet(() ->
            ResponseEntity.of(
                    ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Заявка не найдена"))
                .build());
  }

  @GetMapping
  @Operation(
      summary = "Получить список заявок",
      description =
          "Возвращает список заявок с фильтрацией и курсорной пагинацией. "
              + "Курсор используется для перехода к следующей странице. ")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Список заявок получен",
        content = @Content(schema = @Schema(implementation = ApplicationListResponse.class))),
    @ApiResponse(
        responseCode = "422",
        description = "Некорректные параметры запроса: limit, cursor или значения фильтров",
        content = @Content),
    @ApiResponse(
        responseCode = "401",
        description = "Отсутствует или неверный токен администратора",
        content = @Content)
  })
  public ResponseEntity<ApplicationListResponse> getApplications(
      @Parameter(description = "Filter by application status", example = "IN_REVIEW")
          @RequestParam(required = false)
          String status,
      @Parameter(description = "Filter by application source", example = "LANDING")
          @RequestParam(required = false)
          String source,
      @Parameter(description = "Filter by latest successful recommendation", example = "accept")
          @RequestParam(required = false)
          String recommendation,
      @Parameter(description = "Inclusive start of creation period") @RequestParam(required = false)
          Instant createdFrom,
      @Parameter(description = "Inclusive end of creation period") @RequestParam(required = false)
          Instant createdTo,
      @Parameter(description = "Search by project title", example = "CRM")
          @RequestParam(required = false)
          String q,
      @Parameter(description = "Cursor for the next page") @RequestParam(required = false)
          String cursor,
      @Parameter(
              description = "Page size, from 1 to 100",
              schema = @Schema(type = "integer", minimum = "1", maximum = "100"))
          @RequestParam(required = false)
          Integer limit) {

    var page =
        applicationListService.list(
            status, source, recommendation, createdFrom, createdTo, q, cursor, limit);

    List<ApplicationListItemResponse> items =
        page.items().stream()
            .map(item ->
                new ApplicationListItemResponse(
                    item.id(),
                    item.number(),
                    item.title(),
                    item.source(),
                    item.status(),
                    item.requesterName(),
                    item.createdAt()))
            .toList();

    return ResponseEntity.ok(new ApplicationListResponse(items, page.nextCursor()));
  }

  @PostMapping("/{id}/transitions")
  @Operation(
      summary = "Изменить статус заявки",
      description = "Принимает целевой статус и комментарий. Актор передаётся в заголовке X-Actor.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Статус изменён или уже установлен",
        content = @Content(schema = @Schema(implementation = TransitionResponse.class))),
    @ApiResponse(responseCode = "400", description = "Некорректный заголовок X-Actor"),
    @ApiResponse(
        responseCode = "401",
        description = "Отсутствует или неверный токен администратора",
        content = @Content),
    @ApiResponse(responseCode = "404", description = "Заявка не найдена", content = @Content),
    @ApiResponse(
        responseCode = "409",
        description = "Заявка была изменена другим запросом",
        content = @Content),
    @ApiResponse(
        responseCode = "422",
        description = "Недопустимый переход или ошибки валидации",
        content = @Content)
  })
  public ResponseEntity<TransitionResponse> transition(
      @Parameter(description = "UUID заявки", in = ParameterIn.PATH) @PathVariable UUID id,
      @Parameter(description = "Актор, инициирующий переход", in = ParameterIn.HEADER)
          @RequestHeader(value = "X-Actor", required = false)
          String actor,
      @Valid @RequestBody TransitionRequest request) {

    if (actor == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Отсутствует заголовок X-Actor");
    }
    String normalizedActor = actor.strip();
    if (normalizedActor.isEmpty()
        || normalizedActor.codePointCount(0, normalizedActor.length()) > 255) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Некорректный заголовок X-Actor");
    }
    var changed =
        applicationService.transition(
            id,
            ApplicationStatus.valueOf(request.status().name()),
            normalizedActor,
            request.comment());
    return ResponseEntity.ok(
        new TransitionResponse(changed.id(), changed.status(), changed.version()));
  }

  @PostMapping("/{id}/evaluations")
  @Operation(
      summary = "Перезапустить оценку заявки",
      description =
          "Создаёт новое задание оценки заявки. "
              + "Если уже выполняется активное задание, возвращается конфликт.")
  @ApiResponses({
    @ApiResponse(responseCode = "202", description = "Задание оценки принято"),
    @ApiResponse(
        responseCode = "401",
        description = "Отсутствует или неверный токен администратора",
        content = @Content),
    @ApiResponse(responseCode = "404", description = "Заявка не найдена", content = @Content),
    @ApiResponse(
        responseCode = "409",
        description = "Оценка отключена или для заявки уже выполняется оценка",
        content = @Content)
  })
  public ResponseEntity<Void> restartEvaluation(
      @Parameter(description = "UUID заявки", in = ParameterIn.PATH) @PathVariable UUID id) {

    evaluationApplicationService.restartEvaluation(id);

    return ResponseEntity.accepted().build();
  }
}
