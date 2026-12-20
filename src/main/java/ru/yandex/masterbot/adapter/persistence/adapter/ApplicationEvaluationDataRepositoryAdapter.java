package ru.yandex.masterbot.adapter.persistence.adapter;

import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import ru.yandex.masterbot.adapter.persistence.entity.ApplicationEntity;
import ru.yandex.masterbot.adapter.persistence.repository.ApplicationJpaRepository;
import ru.yandex.masterbot.application.evaluation.model.ApplicationEvaluationData;
import ru.yandex.masterbot.port.out.ApplicationEvaluationDataRepository;

/** Persistence-адаптер для получения данных заявки, необходимых оценщику. */
@Repository
@RequiredArgsConstructor
public class ApplicationEvaluationDataRepositoryAdapter
    implements ApplicationEvaluationDataRepository {

  private final ApplicationJpaRepository applicationJpaRepository;

  @Override
  public Optional<ApplicationEvaluationData> findById(UUID id) {
    return applicationJpaRepository.findById(id).map(this::toApplicationEvaluationData);
  }

  private ApplicationEvaluationData toApplicationEvaluationData(ApplicationEntity entity) {
    return new ApplicationEvaluationData(
        entity.getId(),
        entity.getProjectName(),
        entity.getCustomerOrganization(),
        entity.getProductDescription(),
        entity.getExpectedResultMvp(),
        entity.getTechStackRequirements(),
        entity.getDeadlineText(),
        entity.getCustomerContact());
  }
}
