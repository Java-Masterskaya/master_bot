package ru.yandex.masterbot.adapter.persistence.mapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.adapter.persistence.entity.ApplicationEntity;
import ru.yandex.masterbot.adapter.persistence.entity.StatusHistoryEntity;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.StatusChange;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.requester.Requester;

@Component
public class ApplicationMapper {

  /**
   * Создаёт сущность из явных параметров.
   *
   * <p>Бриф раскладывается по колонкам внутри {@link ApplicationEntity#create}: {@code
   * project_name}, {@code customer_organization}, {@code product_description}, {@code
   * expected_result_mvp}, {@code tech_stack_requirements}, {@code deadline_text}, {@code
   * customer_contact}.
   */
  public ApplicationEntity toEntity(
      UUID id,
      String source,
      Brief brief,
      Requester requester,
      Map<String, Object> rawPayload,
      Instant createdAt) {

    return ApplicationEntity.create(id, source, brief, requester, rawPayload, createdAt);
  }

  /**
   * Восстанавливает доменный агрегат из сущности БД.
   *
   * <p>Переносит только поля, входящие в {@link Application}: id, number, source, status, version и
   * историю. Бриф, requester и raw_payload остаются в infrastructure-слое и в домен не попадают.
   */
  public Application toDomain(ApplicationEntity entity, List<StatusHistoryEntity> historyEntities) {

    List<StatusChange> history =
        historyEntities.stream()
            .filter(item -> item.getOldStatus() != null)
            .map(item ->
                new StatusChange(
                    item.getOldStatus(),
                    item.getNewStatus(),
                    item.getChangedBy(),
                    item.getReason(),
                    item.getCreatedAt()))
            .toList();

    return Application.restore(
        entity.getId(),
        entity.getNumber(),
        entity.getSource(),
        entity.getStatus(),
        entity.getVersion(),
        history);
  }
}
