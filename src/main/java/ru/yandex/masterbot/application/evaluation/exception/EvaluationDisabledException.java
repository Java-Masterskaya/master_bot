package ru.yandex.masterbot.application.evaluation.exception;

public class EvaluationDisabledException extends RuntimeException {

  public EvaluationDisabledException() {
    super("Evaluation is disabled");
  }
}
