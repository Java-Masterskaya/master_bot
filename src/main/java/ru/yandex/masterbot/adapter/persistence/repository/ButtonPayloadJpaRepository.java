package ru.yandex.masterbot.adapter.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.yandex.masterbot.adapter.persistence.entity.ButtonPayloadEntity;

public interface ButtonPayloadJpaRepository extends JpaRepository<ButtonPayloadEntity, String> {}
