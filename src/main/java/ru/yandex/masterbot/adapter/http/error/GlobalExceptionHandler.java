package ru.yandex.masterbot.adapter.http.error;

import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.OptimisticLockException;
import java.util.List;
import java.util.Map;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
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
}
