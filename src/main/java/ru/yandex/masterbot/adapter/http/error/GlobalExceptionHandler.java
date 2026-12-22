package ru.yandex.masterbot.adapter.http.error;

import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.OptimisticLockException;
import java.util.List;
import java.util.Map;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import ru.yandex.masterbot.application.admin.InvalidApplicationListRequestException;
import ru.yandex.masterbot.application.evaluation.exception.ApplicationNotFoundException;
import ru.yandex.masterbot.application.evaluation.exception.EvaluationAlreadyRunningException;
import ru.yandex.masterbot.application.evaluation.exception.EvaluationDisabledException;
import ru.yandex.masterbot.application.intake.IdempotencyConflictException;
import ru.yandex.masterbot.config.PayloadTooLargeException;
import ru.yandex.masterbot.domain.IllegalStatusTransitionException;

/** Общая обработка ошибок HTTP API. */
@RestControllerAdvice
public class GlobalExceptionHandler {

  @ExceptionHandler(IllegalStatusTransitionException.class)
  public ProblemDetail handleInvalidTransition(IllegalStatusTransitionException error) {
    return ProblemDetail.forStatusAndDetail(
        HttpStatus.UNPROCESSABLE_ENTITY,
        "Переход из %s в %s недопустим.".formatted(error.from(), error.to()));
  }

  @ExceptionHandler({OptimisticLockingFailureException.class, OptimisticLockException.class})
  public ProblemDetail handleConcurrentTransition() {
    return ProblemDetail.forStatusAndDetail(
        HttpStatus.CONFLICT, "Заявка была изменена другим запросом.");
  }

  @ExceptionHandler(EntityNotFoundException.class)
  public ProblemDetail handleMissingApplication() {
    return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Заявка не найдена.");
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<ProblemDetail> handleValidationException(
      MethodArgumentNotValidException exception) {

    List<Map<String, String>> fieldErrors =
        exception.getBindingResult().getFieldErrors().stream()
            .map(error ->
                Map.of(
                    "field",
                    error.getField(),
                    "message",
                    error.getDefaultMessage() == null
                        ? "Некорректное значение"
                        : error.getDefaultMessage()))
            .toList();

    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.UNPROCESSABLE_ENTITY, "Переданные данные не прошли проверку");
    problem.setTitle("Validation failed");
    problem.setProperty("fieldErrors", fieldErrors);

    return ResponseEntity.unprocessableEntity().body(problem);
  }

  @ExceptionHandler(IdempotencyConflictException.class)
  public ResponseEntity<ProblemDetail> handleIdempotencyConflict(IdempotencyConflictException e) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.UNPROCESSABLE_ENTITY,
            "Idempotency-Key уже использован с другим телом запроса");
    problem.setTitle("Idempotency conflict");
    problem.setProperty("idempotencyKey", e.getKey());

    return ResponseEntity.unprocessableEntity().body(problem);
  }

  @ExceptionHandler(PayloadTooLargeException.class)
  public ResponseEntity<ProblemDetail> handlePayloadTooLarge(PayloadTooLargeException e) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.PAYLOAD_TOO_LARGE, e.getMessage());
    problem.setTitle("Payload too large");

    return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(problem);
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<ProblemDetail> handleNotReadable(HttpMessageNotReadableException e) {
    Throwable cause = e.getCause();

    while (cause != null) {
      if (cause instanceof PayloadTooLargeException ptle) {
        ProblemDetail problem =
            ProblemDetail.forStatusAndDetail(HttpStatus.PAYLOAD_TOO_LARGE, ptle.getMessage());
        problem.setTitle("Payload too large");

        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(problem);
      }
      cause = cause.getCause();
    }

    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Некорректное тело запроса");
    problem.setTitle("Malformed request");

    return ResponseEntity.badRequest().body(problem);
  }

  @ExceptionHandler(InvalidApplicationListRequestException.class)
  public ResponseEntity<ProblemDetail> handleInvalidApplicationListRequest(
      InvalidApplicationListRequestException exception) {

    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, exception.getMessage());
    problem.setTitle("Invalid application list request");

    return ResponseEntity.unprocessableEntity().body(problem);
  }

  /** Заявка не найдена. */
  @ExceptionHandler(ApplicationNotFoundException.class)
  public ResponseEntity<ProblemDetail> handleApplicationNotFound(
      ApplicationNotFoundException exception) {

    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
    problem.setTitle("Application not found");

    return ResponseEntity.status(HttpStatus.NOT_FOUND).body(problem);
  }

  /** Для заявки уже существует активное задание оценки. */
  @ExceptionHandler(EvaluationAlreadyRunningException.class)
  public ResponseEntity<ProblemDetail> handleEvaluationAlreadyRunning(
      EvaluationAlreadyRunningException exception) {

    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
    problem.setTitle("Evaluation already running");

    return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
  }

  @ExceptionHandler(EvaluationDisabledException.class)
  public ResponseEntity<ProblemDetail> handleEvaluationDisabled(
      EvaluationDisabledException exception) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
    problem.setTitle("Evaluation disabled");
    return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
  }
}
