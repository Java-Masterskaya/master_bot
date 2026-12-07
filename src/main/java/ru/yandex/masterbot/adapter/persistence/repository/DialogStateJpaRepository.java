package ru.yandex.masterbot.adapter.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.yandex.masterbot.adapter.persistence.entity.DialogStateEntity;
import ru.yandex.masterbot.adapter.persistence.entity.DialogStateEntityId;

public interface DialogStateJpaRepository
    extends JpaRepository<DialogStateEntity, DialogStateEntityId> {}
