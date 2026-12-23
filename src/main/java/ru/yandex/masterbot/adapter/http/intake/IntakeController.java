package ru.yandex.masterbot.adapter.http.intake;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import ru.yandex.masterbot.adapter.http.intake.dto.IntakeApplicationRequest;
import ru.yandex.masterbot.adapter.http.intake.dto.IntakeApplicationResponse;
import ru.yandex.masterbot.application.intake.IntakeApplicationService;
import ru.yandex.masterbot.domain.Application;

/** REST-контроллер публичного приёма заявок. */
@RestController
@RequestMapping("/api/v1/intake/applications")
@Tag(name = "Intake", description = "Публичный API приёма заявок")
public class IntakeController {

  private final IntakeApplicationService intakeService;
  private final IntakeApplicationMapper mapper;
  private final ObjectMapper objectMapper;

  public IntakeController(
      IntakeApplicationService intakeService,
      IntakeApplicationMapper mapper,
      ObjectMapper objectMapper) {
    this.intakeService = intakeService;
    this.mapper = mapper;
    this.objectMapper = objectMapper;
  }

  @PostMapping
  @Operation(
      summary = "Принять новую заявку",
      description =
          "Принимает заявку из лендинг-формы. Для защиты от повторной отправки "
              + "требуется уникальный Idempotency-Key. Повтор с тем же телом возвращает "
              + "ранее созданную заявку (200); повтор с другим телом — 422.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "201",
        description = "Заявка принята",
        content = @Content(schema = @Schema(implementation = IntakeApplicationResponse.class))),
    @ApiResponse(
        responseCode = "200",
        description = "Возвращена ранее созданная заявка при повторном запросе",
        content = @Content(schema = @Schema(implementation = IntakeApplicationResponse.class))),
    @ApiResponse(
        responseCode = "401",
        description = "Не передан или недействителен intake-токен",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
    @ApiResponse(
        responseCode = "422",
        description = "Некорректные данные или Idempotency-Key использован с другим телом запроса",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
    @ApiResponse(
        responseCode = "429",
        description = "Превышен лимит запросов",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class))),
    @ApiResponse(responseCode = "501", description = "Реализация будет добавлена позднее")
  })
  public ResponseEntity<IntakeApplicationResponse> createApplication(
      @Parameter(
              description = "Ключ идемпотентности в формате UUID",
              required = true,
              example = "550e8400-e29b-41d4-a716-446655440000")
          @RequestHeader(value = "Idempotency-Key", required = false)
          UUID idempotencyKey,
      @Valid @RequestBody IntakeApplicationRequest request)
      throws IOException {
    if (idempotencyKey == null) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Отсутствует Idempotency-Key");
    }

    JsonNode rawBody = objectMapper.valueToTree(request);

    IntakeApplicationService.Result result =
        intakeService.accept(
            idempotencyKey.toString(),
            rawBody,
            mapper.toBrief(request),
            mapper.toRequester(request));

    Application app = result.application();
    IntakeApplicationResponse body = new IntakeApplicationResponse(app.id(), app.number());

    return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(body);
  }
}
