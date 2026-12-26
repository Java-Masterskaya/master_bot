package ru.yandex.masterbot.adapter.persistence;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.adapter.persistence.entity.ApplicationEntity;
import ru.yandex.masterbot.adapter.persistence.entity.StatusHistoryEntity;
import ru.yandex.masterbot.adapter.persistence.mapper.ApplicationMapper;
import ru.yandex.masterbot.adapter.persistence.repository.ApplicationJpaRepository;
import ru.yandex.masterbot.adapter.persistence.repository.StatusHistoryJpaRepository;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.requester.Requester;
import ru.yandex.masterbot.port.ApplicationDetailsQuery;
import ru.yandex.masterbot.port.ApplicationQuery;

@Repository
public class ApplicationQueryAdapter implements ApplicationQuery, ApplicationDetailsQuery {

  private final ApplicationJpaRepository applicationRepository;
  private final StatusHistoryJpaRepository historyRepository;
  private final ApplicationMapper mapper;
  private final EvaluationDetailsReader evaluationReader;

  public ApplicationQueryAdapter(
      ApplicationJpaRepository applicationRepository,
      StatusHistoryJpaRepository historyRepository,
      ApplicationMapper mapper,
      EvaluationDetailsReader evaluationReader) {
    this.applicationRepository = applicationRepository;
    this.historyRepository = historyRepository;
    this.mapper = mapper;
    this.evaluationReader = evaluationReader;
  }

  @Override
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Optional<Details> findDetails(UUID id) {
    return applicationRepository
        .findById(id)
        .map(entity -> {
          Requester requester =
              entity.getRequesterChannel() == null
                      && entity.getRequesterUserId() == null
                      && entity.getRequesterChatId() == null
                      && entity.getRequesterName() == null
                  ? null
                  : new Requester(
                      entity.getRequesterChannel(),
                      entity.getRequesterUserId(),
                      entity.getRequesterChatId(),
                      entity.getRequesterName());
          Brief brief =
              new Brief(
                  Map.of(
                      BriefField.PROJECT_NAME, entity.getProjectName(),
                      BriefField.CUSTOMER_ORGANIZATION, entity.getCustomerOrganization(),
                      BriefField.PRODUCT_DESCRIPTION, entity.getProductDescription(),
                      BriefField.EXPECTED_RESULT_MVP, entity.getExpectedResultMvp(),
                      BriefField.TECH_STACK_REQUIREMENTS, entity.getTechStackRequirements(),
                      BriefField.DEADLINE_TEXT, entity.getDeadlineText(),
                      BriefField.CUSTOMER_CONTACT, entity.getCustomerContact()));
          List<HistoryEntry> history =
              historyRepository.findByApplicationIdOrderByCreatedAtAscIdAsc(id).stream()
                  .map(entry ->
                      new HistoryEntry(
                          entry.getOldStatus(),
                          entry.getNewStatus(),
                          entry.getReason(),
                          entry.getChangedBy(),
                          entry.getCreatedAt()))
                  .toList();
          return new Details(
              entity.getId(),
              entity.getNumber(),
              entity.getSource(),
              requester,
              brief,
              entity.getRawPayload(),
              entity.getStatus(),
              history,
              evaluationReader.findLatest(id).orElse(null),
              entity.getVersion(),
              entity.getCreatedAt(),
              entity.getUpdatedAt());
        });
  }

  @Override
  public List<Application> findRecentByRequester(Requester requester, int limit) {
    if (requester == null || limit <= 0) {
      return List.of();
    }

    List<ApplicationEntity> entities;

    if (requester.userId() != null && !requester.userId().isBlank()) {
      entities =
          applicationRepository.findByRequesterChannelAndRequesterUserIdOrderByCreatedAtDesc(
              requester.channel(), requester.userId(), PageRequest.of(0, limit));
    } else if (requester.chatId() != null && !requester.chatId().isBlank()) {
      entities =
          applicationRepository.findByRequesterChannelAndRequesterChatIdOrderByCreatedAtDesc(
              requester.channel(), requester.chatId(), PageRequest.of(0, limit));
    } else {
      return List.of();
    }

    if (entities.isEmpty()) {
      return List.of();
    }

    List<UUID> applicationIds = entities.stream().map(ApplicationEntity::getId).toList();

    List<StatusHistoryEntity> history =
        historyRepository.findByApplicationIdInOrderByCreatedAtAsc(applicationIds);

    var historyByApplicationId =
        history.stream()
            .collect(java.util.stream.Collectors.groupingBy(item -> item.getApplication().getId()));

    return entities.stream()
        .map(entity ->
            mapper.toDomain(entity, historyByApplicationId.getOrDefault(entity.getId(), List.of())))
        .toList();
  }
}
