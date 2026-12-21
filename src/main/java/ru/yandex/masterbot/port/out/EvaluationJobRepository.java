package ru.yandex.masterbot.port.out;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;
import ru.yandex.masterbot.application.evaluation.EvaluationJob;
import ru.yandex.masterbot.domain.evaluation.EvaluationJobStatus;

/** Порт для хранения и управления заданиями оценки. */
public interface EvaluationJobRepository {

  /**
   * Проверяет наличие активного задания для заявки.
   *
   * @param applicationId идентификатор заявки
   * @param statuses статусы, считающиеся активными
   * @return true, если активное задание существует
   */
  boolean existsByApplicationIdAndStatusIn(
      UUID applicationId, Collection<EvaluationJobStatus> statuses);

  /**
   * Сохраняет задание оценки.
   *
   * @param job задание оценки
   */
  void save(EvaluationJob job);

  /**
   * Переводит просроченные выполняющиеся задания в FAILED.
   *
   * @param now текущее время
   * @param deadline предельное время блокировки
   * @return количество завершённых с ошибкой заданий
   */
  int failExpiredJobs(Instant now, Instant deadline);
}
