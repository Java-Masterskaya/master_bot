package ru.yandex.masterbot.adapter.persistence.application;

import jakarta.persistence.EntityNotFoundException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.adapter.persistence.entity.ApplicationEntity;
import ru.yandex.masterbot.adapter.persistence.entity.StatusHistoryEntity;
import ru.yandex.masterbot.adapter.persistence.mapper.ApplicationMapper;
import ru.yandex.masterbot.adapter.persistence.repository.ApplicationJpaRepository;
import ru.yandex.masterbot.adapter.persistence.repository.StatusHistoryJpaRepository;
import ru.yandex.masterbot.application.application.ApplicationStatusNotifications;
import ru.yandex.masterbot.application.application.ApplicationStore;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.requester.Requester;

@Repository
public class ApplicationStoreAdapter implements ApplicationStore {

  private final ApplicationJpaRepository applicationRepository;
  private final StatusHistoryJpaRepository historyRepository;
  private final ApplicationMapper mapper;
  private final ApplicationStatusNotifications notifications;

  public ApplicationStoreAdapter(
      ApplicationJpaRepository applicationRepository,
      StatusHistoryJpaRepository historyRepository,
      ApplicationMapper mapper,
      ApplicationStatusNotifications notifications) {
    this.applicationRepository = applicationRepository;
    this.historyRepository = historyRepository;
    this.mapper = mapper;
    this.notifications = notifications;
  }

  @Override
  @Transactional
  public Application create(Brief brief, String source, Requester requester) {
    ApplicationEntity entity =
        ApplicationEntity.create(
            UUID.randomUUID(), source, brief, requester, Map.of(), Instant.now());

    ApplicationEntity savedEntity = applicationRepository.saveAndFlush(entity);

    return mapper.toDomain(savedEntity, List.of());
  }

  @Override
  @Transactional
  public Application create(
      Brief brief, String source, Requester requester, Map<String, Object> rawPayload) {
    ApplicationEntity entity =
        ApplicationEntity.create(
            UUID.randomUUID(), source, brief, requester, rawPayload, Instant.now());
    return mapper.toDomain(applicationRepository.saveAndFlush(entity), List.of());
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<Application> findById(UUID id) {
    return applicationRepository
        .findById(id)
        .map(e ->
            mapper.toDomain(
                e, historyRepository.findByApplicationIdInOrderByCreatedAtAsc(List.of(id))));
  }

  @Override
  @Transactional
  public Application transition(UUID id, ApplicationStatus target, String actor, String comment) {

    ApplicationEntity entity =
        applicationRepository
            .findById(id)
            .orElseThrow(() -> new EntityNotFoundException("Application not found: " + id));

    List<StatusHistoryEntity> history =
        historyRepository.findByApplicationIdInOrderByCreatedAtAsc(List.of(id));

    Application application = mapper.toDomain(entity, history);
    if (application.status() == target) {
      return application;
    }

    Instant now = Instant.now();

    // Проверяем допустимость перехода средствами доменной модели.
    Application changed = application.changeStatus(target, actor, comment, now);

    entity.changeStatus(target, now);
    ApplicationEntity savedEntity = applicationRepository.saveAndFlush(entity);

    StatusHistoryEntity historyEntry =
        new StatusHistoryEntity(entity, application.status(), target, actor, comment, now);

    historyRepository.saveAndFlush(historyEntry);

    notifications.enqueue(
        changed,
        new Requester(
            entity.getRequesterChannel(),
            entity.getRequesterUserId(),
            entity.getRequesterChatId(),
            entity.getRequesterName()));

    List<StatusHistoryEntity> updatedHistory =
        historyRepository.findByApplicationIdInOrderByCreatedAtAsc(List.of(id));

    return mapper.toDomain(savedEntity, updatedHistory);
  }
}
