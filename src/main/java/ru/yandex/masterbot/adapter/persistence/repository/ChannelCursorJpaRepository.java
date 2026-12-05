package ru.yandex.masterbot.adapter.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.yandex.masterbot.adapter.persistence.entity.ChannelCursorEntity;

public interface ChannelCursorJpaRepository extends JpaRepository<ChannelCursorEntity, String> {}
