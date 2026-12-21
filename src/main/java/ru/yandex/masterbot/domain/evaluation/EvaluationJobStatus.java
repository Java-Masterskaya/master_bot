package ru.yandex.masterbot.domain.evaluation;

/** Статусы жизненного цикла задания оценки. */
public enum EvaluationJobStatus {
  PENDING,
  RUNNING,
  RETRY,
  COMPLETED,
  FAILED
}
