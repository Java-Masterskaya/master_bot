package ru.yandex.masterbot.adapter.http.admin.dto;

import java.util.UUID;
import ru.yandex.masterbot.domain.ApplicationStatus;

/** Текущее состояние заявки после обработки перехода. */
public record TransitionResponse(UUID id, ApplicationStatus status, long version) {}
