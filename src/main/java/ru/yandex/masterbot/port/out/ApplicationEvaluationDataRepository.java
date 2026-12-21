package ru.yandex.masterbot.port.out;

import java.util.Optional;
import java.util.UUID;
import ru.yandex.masterbot.application.evaluation.model.ApplicationEvaluationData;

/** Порт для получения данных заявки, необходимых оценщику. */
public interface ApplicationEvaluationDataRepository {

  /**
   * Возвращает данные заявки.
   *
   * @param id идентификатор заявки
   * @return данные заявки, если она существует
   */
  Optional<ApplicationEvaluationData> findById(UUID id);
}
