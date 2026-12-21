package ru.yandex.masterbot.application.evaluation.exception;

import java.util.UUID;

public class EvaluationAlreadyRunningException extends RuntimeException {

  public EvaluationAlreadyRunningException(UUID id) {
    super("Evaluation is already active for application: " + id);
  }
}
