package ru.yandex.masterbot.adapter.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.yandex.masterbot.adapter.persistence.entity.DialogStateEntity;
import ru.yandex.masterbot.adapter.persistence.entity.embeddable.DialogStateId;

/**
 * Spring Data JPA репозиторий для хранения состояний диалогов.
 *
 * <p>Позволяет находить, сохранять и удалять состояние диалога по составному идентификатору
 * (channel, userId).
 */
public interface DialogStatesJpaRepository extends JpaRepository<DialogStateEntity, DialogStateId> {

  /**
   * Удаляет состояние диалога пользователя в указанном канале.
   *
   * @param channel канал коммуникации
   * @param userId идентификатор пользователя
   */
  void deleteByIdChannelAndIdUserId(String channel, String userId);
}
